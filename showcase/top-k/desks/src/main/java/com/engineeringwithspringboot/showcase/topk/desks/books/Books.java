package com.engineeringwithspringboot.showcase.topk.desks.books;

import com.engineeringwithspringboot.showcase.topk.desks.OnlyInTheDemo;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What the desks lent, sealed and handed in (contracts/stand-in.md). A loan that isn't written here was never lent: everything
 * the desks do begins with a commit, so a crash at any moment loses nothing and changes no request.
 */
@OnlyInTheDemo
@Component
public class Books {

    /** For the few statements whose work grows with the books; everything else has the pool's 3 s. */
    private static final int PATIENT_MILLIS = 60_000;

    /** What a desk with nothing waiting has collected becomes its next requests, in the order it was lent. */
    private static final String SEAL = """
            WITH taken AS (
                DELETE FROM collected c
                WHERE NOT EXISTS (SELECT FROM requests r WHERE r.desk_id = c.desk_id AND r.state = 'waiting')
                RETURNING c.id, c.desk_id, c.title_ids, c.loaned_at
            ), loans AS (
                SELECT t.desk_id, l.title_id, l.loaned_at, row_number() OVER (PARTITION BY t.desk_id ORDER BY t.id, l.place) - 1 AS n
                FROM taken t, unnest(t.title_ids, t.loaned_at) WITH ORDINALITY AS l (title_id, loaned_at, place)
            )
            INSERT INTO requests (desk_id, title_ids, loaned_at)
            SELECT desk_id, array_agg(title_id ORDER BY n), array_agg(loaned_at ORDER BY n)
            FROM loans GROUP BY desk_id, n / %1$d ORDER BY desk_id, n / %1$d""".formatted(Sealed.MOST);

    /** {@link Reach#reaches}, in the database. */
    private static final String IN_REACH = "(NOT :cut AND NOT (:away AND desk_id = '" + Reach.VAN + "'))";

    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final JdbcClient db;
    private final TransactionTemplate transaction;

    Books(DataSource source, JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        this.source = source;
        this.jdbc = jdbc;
        this.db = JdbcClient.create(jdbc);
        this.transaction = new TransactionTemplate(transactions);
    }

    /** Writes down what each desk has lent, then seals what can be sealed. All of it or nothing. */
    public void lend(Map<String, List<Loan>> lent) {
        patiently(() -> {
            count(lent);
            write("INSERT INTO collected (desk_id, title_ids, loaned_at) VALUES (?, ?::text[], ?::timestamptz[])", lent);
            jdbc.update(SEAL);
            return null;
        });
    }

    /** Seals the first loans, once per database. */
    public void lendFirst(Supplier<Map<String, List<Loan>>> loans) {
        if (db.sql("SELECT EXISTS (SELECT FROM first_loans)").query(Boolean.class).single()) {
            return;
        }
        patiently(() -> {
            db.sql("INSERT INTO first_loans DEFAULT VALUES").update();
            var lent = loans.get();
            count(lent);
            for (int from = 0; !lent.isEmpty(); from += Sealed.MOST) {
                int start = from;
                var next = new TreeMap<String, List<Loan>>();
                lent.forEach((desk, all) -> {
                    if (all.size() > start) {
                        next.put(desk, all.subList(start, Math.min(all.size(), start + Sealed.MOST)));
                    }
                });
                if (next.isEmpty()) {
                    break;
                }
                write("INSERT INTO requests (desk_id, title_ids, loaned_at, is_first) VALUES (?, ?::text[], ?::timestamptz[], true)", next);
            }
            return null;
        });
    }

    /** The desks that have something they can send now. */
    public Set<String> waiting(Reach reach) {
        return new HashSet<>(db.sql("SELECT DISTINCT desk_id FROM requests WHERE state = 'waiting' AND (is_first OR " + IN_REACH + ")")
                .param("cut", reach.lineCut()).param("away", reach.vanAway()).query(String.class).list());
    }

    /**
     * The desk's oldest request that it may send, noted as sent before anybody sends it.
     *
     * @param mayBegin false: only one that may have been sent before
     */
    public Optional<Sealed> next(String deskId, Reach reach, boolean mayBegin) {
        return db.sql("""
                        UPDATE requests SET sent = true
                        WHERE id = (SELECT id FROM requests
                                    WHERE desk_id = :desk AND state = 'waiting' AND (is_first OR :reaches) AND (sent OR :mayBegin)
                                    ORDER BY id LIMIT 1)
                        RETURNING id, desk_id, request_key, title_ids, loaned_at, is_first""")
                .param("desk", deskId).param("reaches", reach.reaches(deskId)).param("mayBegin", mayBegin)
                .query(Books::sealed).optional();
    }

    /** It has its 202. */
    public void settle(Sealed request, Instant acceptedAt) {
        db.sql("""
                        WITH settled AS (
                            UPDATE requests SET state = 'handed-in', accepted_at = :at WHERE id = :id AND state = 'waiting'
                            RETURNING desk_id, loans
                        )
                        UPDATE desks d SET handed_in = handed_in + s.loans FROM settled s WHERE d.desk_id = s.desk_id""")
                .param("at", acceptedAt.atOffset(ZoneOffset.UTC)).param("id", request.id()).update();
    }

    /** Dueslip will never take it: it is the office's now. */
    public void refuse(Sealed request) {
        db.sql("UPDATE requests SET state = 'refused' WHERE id = :id AND state = 'waiting'").param("id", request.id()).update();
    }

    /**
     * @param ready   the first loans have all been handed in
     * @param onBoard lent in the van and not handed in
     * @param waiting requests that are still to be sent, or sent again
     */
    public record Figures(boolean ready, long lent, long handedIn, long onBoard, int waiting) {

        public long toHandIn() {
            return lent - handedIn;
        }
    }

    public Figures figures() {
        return db.sql("""
                        SELECT sum(lent) AS lent, sum(handed_in) AS handed_in,
                               sum(lent - handed_in) FILTER (WHERE desk_id = 'van-1') AS on_board,
                               (SELECT count(*) FROM requests WHERE state = 'waiting') AS waiting,
                               EXISTS (SELECT FROM first_loans)
                                   AND NOT EXISTS (SELECT FROM requests WHERE state <> 'handed-in' AND is_first) AS ready
                        FROM desks""")
                .query((row, n) -> new Figures(row.getBoolean("ready"), row.getLong("lent"), row.getLong("handed_in"),
                        row.getLong("on_board"), row.getInt("waiting"))).single();
    }

    /**
     * What stands between the books and a comparison.
     *
     * @param sent       requests that may have been sent and have no 202: Dueslip may have counted them, or not
     * @param behindLine those of them that a cut line holds up
     * @param more       whether desks that can be reached have still something to hand in
     */
    public record Unsettled(int sent, int behindLine, boolean more) {
    }

    public Unsettled unsettled(Reach reach) {
        return db.sql("""
                        SELECT count(*) FILTER (WHERE sent) AS sent, count(*) FILTER (WHERE sent AND NOT is_first) AS behind_line,
                               count(*) FILTER (WHERE is_first OR %1$s) > 0 OR EXISTS (SELECT FROM collected WHERE %1$s) AS more
                        FROM requests WHERE state = 'waiting'""".formatted(IN_REACH))
                .param("cut", reach.lineCut()).param("away", reach.vanAway())
                .query((row, n) -> new Unsettled(row.getInt("sent"), row.getInt("behind_line"), row.getBoolean("more"))).single();
    }

    /** When Dueslip gave its last 202, by its own clock. */
    public Optional<Instant> lastAcceptedAt() {
        return db.sql("SELECT max(accepted_at) AS last FROM requests").query((row, n) -> Optional.ofNullable(
                row.getObject("last", OffsetDateTime.class)).map(OffsetDateTime::toInstant)).single();
    }

    /** From the start on and before the end; null: without one. */
    public record Span(Instant start, Instant end) {
    }

    /** The loans with a 202 in each of the spans, by title, counted loan by loan. A title without any isn't in it. */
    public List<Map<String, Long>> handedIn(List<Span> spans) {
        return patiently(() -> spans.stream().map(span -> {
            var loans = new HashMap<String, Long>();
            db.sql("""
                            SELECT l.title_id, count(*) AS loans
                            FROM requests r, unnest(r.title_ids, r.loaned_at) AS l (title_id, loaned_at)
                            WHERE r.state = 'handed-in' AND l.loaned_at >= coalesce(:start::timestamptz, '-infinity')
                              AND l.loaned_at < coalesce(:end::timestamptz, 'infinity')
                            GROUP BY l.title_id""")
                    .param("start", time(span.start()), Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("end", time(span.end()), Types.TIMESTAMP_WITH_TIMEZONE)
                    .query(row -> {
                        loans.put(row.getString("title_id"), row.getLong("loans"));
                    });
            return Map.copyOf(loans);
        }).toList());
    }

    private static OffsetDateTime time(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    /** In the order of the desks, everywhere: nobody waits for each other in a circle. */
    private void count(Map<String, List<Loan>> lent) {
        jdbc.batchUpdate("UPDATE desks SET lent = lent + ? WHERE desk_id = ?", new TreeMap<>(lent).entrySet().stream()
                .map(desk -> new Object[] {desk.getValue().size(), desk.getKey()}).toList());
    }

    private void write(String insert, Map<String, List<Loan>> lent) {
        jdbc.batchUpdate(insert, new TreeMap<>(lent).entrySet().stream().map(desk -> new Object[] {desk.getKey(),
                desk.getValue().stream().map(loan -> '"' + loan.titleId() + '"').collect(Collectors.joining(",", "{", "}")),
                desk.getValue().stream().map(loan -> loan.loanedAt().toString()).collect(Collectors.joining(",", "{", "}"))}).toList());
    }

    private <T> T patiently(Supplier<T> work) {
        return transaction.execute(status -> {
            var connection = DataSourceUtils.getConnection(source);
            try {
                connection.setNetworkTimeout(Runnable::run, PATIENT_MILLIS);          // the pool sets it back
            } catch (SQLException e) {
                throw jdbc.getExceptionTranslator().translate("waiting longer", null, e);
            } finally {
                DataSourceUtils.releaseConnection(connection, source);
            }
            return work.get();
        });
    }

    private static Sealed sealed(ResultSet row, int n) throws SQLException {
        var titles = (String[]) row.getArray("title_ids").getArray();
        var times = (Timestamp[]) row.getArray("loaned_at").getArray();
        var loans = new ArrayList<Loan>(titles.length);
        for (int i = 0; i < titles.length; i++) {
            loans.add(new Loan(titles[i], times[i].toInstant()));
        }
        return new Sealed(row.getLong("id"), row.getString("desk_id"), row.getObject("request_key", UUID.class), List.copyOf(loans),
                row.getBoolean("is_first"));
    }
}
