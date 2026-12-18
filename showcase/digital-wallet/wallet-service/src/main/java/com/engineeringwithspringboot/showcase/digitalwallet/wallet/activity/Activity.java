package com.engineeringwithspringboot.showcase.digitalwallet.wallet.activity;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Person;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Kind;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Movement;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.NotFound;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** What somebody's money did. Every query is filtered by who asks: anyone else's movement doesn't exist for them. */
@Component
public class Activity {

    /** One movement with its entries. */
    public record Told(MovementView movement, List<EntryView> entries) {
    }

    /** @param related the others of the same top-up or cash-out, oldest first */
    public record Story(MovementView movement, List<EntryView> entries, List<Told> related) {
    }

    private static final String COLUMNS = """
            SELECT m.id, m.kind, m.from_account, m.to_account, m.owner_account, m.amount, m.note, m.reference, m.created_at,
                   o.handle AS other_handle, o.name AS other_name, o.kind AS other_kind
            """;
    private static final String OTHER = """
            LEFT JOIN accounts o ON m.kind = 'transfer'
                  AND o.id = CASE m.from_account WHEN :me THEN m.to_account ELSE m.from_account END
            """;

    private final JdbcClient db;

    Activity(JdbcClient db) {
        this.db = db;
    }

    /** Newest first: what is theirs, and what they paid others. Each half reads its own index, a page at most. */
    public Page<MovementView> page(Account me, String cursor, int limit) {
        var after = cursor == null || cursor.isEmpty() ? Cursor.START : Cursor.parse(cursor);
        var rows = db.sql(COLUMNS + """
                FROM ((SELECT * FROM movements
                       WHERE owner_account = :me AND (created_at, id) < (:at, :id)
                       ORDER BY created_at DESC, id DESC LIMIT :limit)
                      UNION ALL
                      (SELECT * FROM movements
                       WHERE from_account = :me AND kind = 'transfer' AND (created_at, id) < (:at, :id)
                       ORDER BY created_at DESC, id DESC LIMIT :limit)) m
                """ + OTHER + "ORDER BY m.created_at DESC, m.id DESC LIMIT :limit")
                .param("me", me.id()).param("at", after.occurredAt()).param("id", after.id()).param("limit", limit + 1)
                .query(seenBy(me)).list();
        return Page.of(rows, limit, last -> Cursor.after(last.occurredAt(), last.id()).text());
    }

    /** @throws NotFound also when it is there, and somebody else's */
    public Story story(Account me, String id) {
        var movement = db.sql(COLUMNS + "FROM movements m " + OTHER
                + "WHERE m.id = :id AND (m.owner_account = :me OR m.from_account = :me)")
                .param("me", me.id()).param("id", id).query(seenBy(me)).optional()
                .orElseThrow(() -> new NotFound("no such movement"));
        var related = movement.reference() == null ? List.<MovementView>of() : db.sql(COLUMNS + "FROM movements m " + OTHER
                + "WHERE m.reference = :reference AND m.owner_account = :me AND m.id <> :id ORDER BY m.created_at, m.id")
                .param("me", me.id()).param("reference", movement.reference()).param("id", id).query(seenBy(me)).list();
        var entries = entries(Stream.concat(Stream.of(movement), related.stream()).map(MovementView::id).toList());
        return new Story(movement, entries.get(id),
                related.stream().map(other -> new Told(other, entries.get(other.id()))).toList());
    }

    /** Each movement's, the payer's first. The parts of a split account are added together. */
    public Map<String, List<EntryView>> entries(List<String> movements) {
        record Entry(String movementId, String account, long amount) {
        }
        return db.sql("""
                SELECT e.movement_id, a.name AS account, sum(e.amount)::bigint AS amount
                FROM entries e JOIN accounts a ON a.id = e.account_id
                WHERE e.movement_id IN (:movements) GROUP BY e.movement_id, a.id ORDER BY amount""")
                .param("movements", movements).query(Entry.class).list().stream()
                .collect(groupingBy(Entry::movementId, mapping(e -> new EntryView(e.account(), e.amount()), toList())));
    }

    private static RowMapper<MovementView> seenBy(Account me) {
        return (row, number) -> MovementView.of(movement(row), me, row.getString("other_handle") == null ? null
                : new Person(row.getString("other_handle"), row.getString("other_name"), row.getString("other_kind")));
    }

    private static Movement movement(ResultSet row) throws SQLException {
        return new Movement(row.getString("id"), Kind.of(row.getString("kind")), row.getString("from_account"),
                row.getString("to_account"), row.getString("owner_account"), row.getLong("amount"), row.getString("note"),
                row.getString("reference"), row.getObject("created_at", OffsetDateTime.class).toInstant());
    }
}
