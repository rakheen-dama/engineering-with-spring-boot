package com.engineeringwithspringboot.showcase.digitalwallet.outside.network;

import com.engineeringwithspringboot.showcase.digitalwallet.outside.OutsideProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.events.Events;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.faults.Faults;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.faults.Faults.Once;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Ids;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.NotFound;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Refused.Code;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.TraceContexts;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The network's records. A key makes one charge or one payout, however many requests carry it and however close together,
 * so a caller that got no answer can ask again. What happens to one, and the event about it, are one transaction.
 */
@Component
public class Payments {

    public record Page(List<Payment> items, String next) {
    }

    record Created(Payment payment, boolean first) {
    }

    private record Row(long seq, Payment payment, long asked, String method, String traceparent) {
    }

    private static final long OVERCHARGE = 100;

    private final JdbcClient db;
    private final Faults faults;
    private final Events events;
    private final TraceContexts traces;
    private final double settleAfter;

    Payments(JdbcClient db, Faults faults, Events events, TraceContexts traces, OutsideProperties properties) {
        this.db = db;
        this.faults = faults;
        this.events = events;
        this.traces = traces;
        this.settleAfter = properties.network().settleAfter().toMillis() / 1000.0;
    }

    Created create(Kind kind, String key, long amount, String methodId, String reference) {
        // First: "refused" promises that this key made nothing.
        var before = byKey(kind, key);
        if (before.isPresent()) {
            return again(before.get(), amount, methodId, reference);
        }
        var method = PaymentMethod.ofId(methodId);
        if (method.isEmpty() || !kind.takes(method.get())) {
            throw new Refused(kind.refused, kind.why);
        }
        return db.sql("INSERT INTO " + kind.table + """
                 (id, idempotency_key, reference, payment_method, asked, amount, traceparent, settles_at)
                VALUES (:id, :key, :reference, :method, :amount, :amount, :trace, now() + make_interval(secs => :after))
                ON CONFLICT (idempotency_key) DO NOTHING RETURNING *""")
                .param("id", Ids.next(kind.prefix)).param("key", key).param("reference", reference)
                .param("method", methodId).param("amount", amount).param("trace", traces.current())
                .param("after", settleAfter).query(Payments::row).optional()
                .map(row -> new Created(row.payment(), true))
                .orElseGet(() -> again(byKey(kind, key).orElseThrow(), amount, methodId, reference));   // at the same moment
    }

    private static Created again(Row row, long amount, String methodId, String reference) {
        if (row.asked() != amount || !row.method().equals(methodId) || !row.payment().reference().equals(reference)) {
            throw new Refused(Code.IDEMPOTENCY_KEY_REUSED, "this key came with another request before");
        }
        return new Created(row.payment(), false);
    }

    private Optional<Row> byKey(Kind kind, String key) {
        return db.sql("SELECT * FROM " + kind.table + " WHERE idempotency_key = :key").param("key", key)
                .query(Payments::row).optional();
    }

    Page page(Kind kind, String reference, long after, int limit) {
        var rows = db.sql("SELECT * FROM " + kind.table + " WHERE seq > :after"
                + (reference == null ? "" : " AND reference = :reference") + " ORDER BY seq LIMIT :limit")
                .param("after", after).param("reference", reference).param("limit", limit + 1)
                .query(Payments::row).list();
        var more = rows.size() > limit;
        var items = more ? rows.subList(0, limit) : rows;
        return new Page(items.stream().map(Row::payment).toList(), more ? String.valueOf(items.getLast().seq()) : null);
    }

    public List<Payment> latest(Kind kind, String reference) {
        var sql = reference == null ? " ORDER BY seq DESC LIMIT 50" : " WHERE reference = :reference ORDER BY seq DESC";
        return db.sql("SELECT * FROM " + kind.table + sql).param("reference", reference).query(Payments::row).list()
                .stream().map(Row::payment).toList();
    }

    /** Ends the one that has been under way longest, if its time has come. */
    @Transactional
    public boolean settleNext(Kind kind) {
        var due = db.sql("SELECT * FROM " + kind.table + """
                 WHERE status = 'processing' AND settles_at <= now() ORDER BY settles_at LIMIT 1
                FOR UPDATE SKIP LOCKED""").query(Payments::row).optional();
        due.ifPresent(row -> {
            String failure = null;
            long amount = row.asked();
            if (kind == Kind.PAYOUT) {
                failure = faults.take(Once.FAIL_NEXT_PAYOUT) ? "account_closed" : null;
            } else if (PaymentMethod.DECLINED_CARD.id().equals(row.method())) {
                failure = "card_declined";
            } else if (faults.take(Once.OVERCHARGE_NEXT_CARD)) {
                amount += OVERCHARGE;
            }
            var status = failure != null ? "failed" : kind == Kind.CHARGE ? "succeeded" : "paid";
            changed(kind, db.sql("UPDATE " + kind.table + """
                     SET status = :status, failure_code = :failure, amount = :amount, settled_at = now()
                    WHERE seq = :seq RETURNING *""")
                    .param("status", status).param("failure", failure).param("amount", amount).param("seq", row.seq())
                    .query(Payments::row).single());
        });
        return due.isPresent();
    }

    @Transactional
    public Payment sendBack(String payoutId) {
        var returned = db.sql("""
                UPDATE payouts SET status = 'returned', failure_code = 'account_closed'
                WHERE id = :id AND status = 'paid' RETURNING *""").param("id", payoutId).query(Payments::row).optional()
                .orElseThrow(() -> whyNotSentBack(payoutId));
        changed(Kind.PAYOUT, returned);
        return returned.payment();
    }

    private RuntimeException whyNotSentBack(String payoutId) {
        return db.sql("SELECT status FROM payouts WHERE id = :id").param("id", payoutId).query(String.class).optional()
                .<RuntimeException>map(status -> new Refused(Code.PAYOUT_NOT_PAID,
                        "only a paid payout can be sent back; this one is " + status))
                .orElseGet(() -> new NotFound("no such payout"));
    }

    private void changed(Kind kind, Row row) {
        var payment = row.payment();
        events.about((kind == Kind.CHARGE ? "charge." : "payout.") + payment.status(),
                new Events.Subject(payment.id(), payment.reference(), payment.amount(), payment.status()), row.traceparent());
    }

    private static Row row(ResultSet row, int number) throws SQLException {
        var settledAt = row.getTimestamp("settled_at");
        return new Row(row.getLong("seq"), new Payment(row.getString("id"), row.getString("reference"),
                row.getLong("amount"), row.getString("status"), row.getString("failure_code"),
                row.getTimestamp("created_at").toInstant(), settledAt == null ? null : settledAt.toInstant()),
                row.getLong("asked"), row.getString("payment_method"), row.getString("traceparent"));
    }
}
