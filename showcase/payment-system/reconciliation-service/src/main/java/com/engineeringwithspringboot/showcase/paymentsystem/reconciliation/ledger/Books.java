package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.ledger;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support.Cursor;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support.Page;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Reads the ledger: a merchant's balance, and the operator's view of every account. */
@Component
public class Books {

    public record Money(String currency, long amount) {
    }

    /** Debits positive, credits negative. */
    public record Account(String account, String currency, long amount) {
    }

    public record Overview(List<Account> accounts, List<Money> totals, long journals) {
    }

    /** A reference whose entries in network_receivable don't net to zero. */
    public record OpenItem(String reference, String paymentIntent, String merchantId, String currency, long amount,
                           Instant since) {
    }

    public record Entry(String account, long amount) {
    }

    public record Journal(long id, String kind, String reference, String merchantId, String currency, Instant postedAt,
                          List<Entry> entries) {
    }

    private static final TypeReference<List<Entry>> ENTRIES = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final JsonMapper json;

    Books(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** What we owe the merchant: a liability is a credit balance, so minus the sum. */
    public List<Money> balance(String merchantId) {
        return jdbc.sql("""
                SELECT currency, -sum(amount)::bigint AS amount FROM entries
                WHERE merchant_id = ? AND account = 'merchant_payable' GROUP BY currency ORDER BY currency""")
                .param(merchantId).query(Money.class).list();
    }

    /** One snapshot, so accounts, totals and the count are of the same moment. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Overview overview() {
        var accounts = jdbc.sql("""
                SELECT account, currency, sum(amount)::bigint AS amount FROM entries
                GROUP BY account, currency ORDER BY account, currency""").query(Account.class).list();
        var totals = jdbc.sql("SELECT currency, sum(amount)::bigint AS amount FROM entries GROUP BY currency ORDER BY currency")
                .query(Money.class).list();
        return new Overview(accounts, totals, jdbc.sql("SELECT count(*) FROM journals").query(Long.class).single());
    }

    /** Oldest first. The payment and the merchant are ours, or what the network's line says about a charge we don't have. */
    public Page<OpenItem> openItems(String cursor, int limit) {
        var after = Cursor.read("open-items", cursor);
        var rows = jdbc.sql("""
                SELECT o.reference, coalesce(c.payment_intent_id, l.order_id) AS payment_intent, o.merchant_id, o.currency,
                       o.amount, o.since
                FROM (SELECT e.reference, e.currency, max(e.merchant_id) AS merchant_id, sum(e.amount)::bigint AS amount,
                             min(j.posted_at) AS since
                      FROM entries e JOIN journals j ON j.id = e.journal_id
                      WHERE e.account = 'network_receivable'
                      GROUP BY e.reference, e.currency HAVING sum(e.amount) <> 0) o
                LEFT JOIN charges c ON c.reference = o.reference
                LEFT JOIN LATERAL (SELECT order_id FROM settlement_lines WHERE reference = o.reference LIMIT 1) l ON true
                WHERE (o.since, o.reference || '/' || o.currency) > (cast(:since AS timestamptz), :tie)
                ORDER BY o.since, o.reference || '/' || o.currency LIMIT :limit""")
                .param("since", Timestamp.from(Instant.EPOCH.plus(after == null ? 0 : after.number(), ChronoUnit.MICROS)))
                .param("tie", after == null || after.tie() == null ? "" : after.tie())
                .param("limit", limit + 1).query(OpenItem.class).list();
        return Page.of(rows, limit, last -> Cursor.of("open-items", ChronoUnit.MICROS.between(Instant.EPOCH, last.since()),
                last.reference() + "/" + last.currency()));
    }

    /** Newest first; of one reference, or of all if that is null. */
    public Page<Journal> journals(String reference, String cursor, int limit) {
        var rows = jdbc.sql("""
                SELECT j.id, j.kind, j.reference, j.merchant_id, j.currency, j.posted_at,
                       (SELECT jsonb_agg(jsonb_build_object('account', account, 'amount', amount) ORDER BY id)
                        FROM entries WHERE journal_id = j.id)::text AS entries
                FROM journals j
                WHERE j.id < :before AND (cast(:reference AS text) IS NULL OR j.reference = :reference)
                ORDER BY j.id DESC LIMIT :limit""")
                .param("before", Cursor.before("journals", cursor)).param("reference", reference)
                .param("limit", limit + 1)
                .query((rs, n) -> new Journal(rs.getLong("id"), rs.getString("kind"), rs.getString("reference"),
                        rs.getString("merchant_id"), rs.getString("currency"), rs.getTimestamp("posted_at").toInstant(),
                        json.readValue(rs.getString("entries"), ENTRIES)))
                .list();
        return Page.of(rows, limit, last -> Cursor.of("journals", last.id()));
    }

    /** A payment's journals, oldest first. */
    public List<Journal> ofPayment(String merchantId, String paymentIntentId) {
        return jdbc.sql("SELECT reference FROM charges WHERE payment_intent_id = ? AND merchant_id = ?")
                .params(paymentIntentId, merchantId).query(String.class).list().stream()
                .flatMap(reference -> journals(reference, null, 10).items().stream())
                .sorted(Comparator.comparingLong(Journal::id)).toList();
    }
}
