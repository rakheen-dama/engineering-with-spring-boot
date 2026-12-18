package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.inquiry;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.ReconciliationProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support.Cursor;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support.Page;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The {@code inquiries} table: the queue of questions to the network, and the operator's list. Postgres's clock. */
@Component
public class Inquiries {

    /** The charge a question is about. */
    public record Subject(String reference, String paymentIntentId, String merchantId, long amount, String currency,
                          String traceparent) {
    }

    /** One try, ours until the lease ends; {@code attempts} says which try it is. */
    record Claim(long id, String reference, String paymentIntentId, String merchantId, long amount, String currency,
                 String traceparent, int attempts) {
    }

    public record View(String reference, String paymentIntent, String merchantId, long amount, String currency,
                       String state, int attempts, int maxAttempts, Instant nextAt, String result, Instant openedAt) {
    }

    /** An inquiry as a fact about its payment: {@code attempt} is the try under way or coming, else the last. */
    public record Progress(String state, int attempt, int maxAttempts, Instant nextAt, String result) {
    }

    private final JdbcClient jdbc;
    private final ReconciliationProperties.Inquiry settings;

    Inquiries(JdbcClient jdbc, ReconciliationProperties properties) {
        this.jdbc = jdbc;
        this.settings = properties.inquiry();
    }

    /** The first question is due some time after the charge became unknown: a slow authorization may still land. */
    public void open(Subject charge, Instant unknownSince) {
        jdbc.sql("""
                INSERT INTO inquiries (reference, payment_intent_id, merchant_id, amount, currency, traceparent, next_at)
                VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (reference) DO NOTHING""")
                .params(charge.reference(), charge.paymentIntentId(), charge.merchantId(), charge.amount(),
                        charge.currency(), charge.traceparent(), Timestamp.from(unknownSince.plus(settings.delay())))
                .update();
    }

    /**
     * Takes up to {@code limit} due inquiries, each for one try. Instances claiming at once skip each other's rows, and
     * a lease that ran out (its process died) makes the row due again.
     */
    @Transactional
    public List<Claim> claim(int limit) {
        jdbc.sql("""
                UPDATE inquiries SET state = 'gave_up', leased_until = NULL, result = 'the last try was interrupted'
                WHERE state = 'open' AND attempts >= ? AND (leased_until IS NULL OR leased_until <= now())""")
                .param(settings.maxAttempts()).update();
        return jdbc.sql("""
                WITH due AS (
                    SELECT id FROM inquiries
                    WHERE state = 'open' AND next_at <= now() AND (leased_until IS NULL OR leased_until <= now())
                      AND attempts < :max
                    ORDER BY next_at, id LIMIT :limit FOR UPDATE SKIP LOCKED)
                UPDATE inquiries i SET attempts = attempts + 1, leased_until = now() + make_interval(secs => :lease)
                FROM due WHERE i.id = due.id
                RETURNING i.id, reference, payment_intent_id, merchant_id, amount, currency, traceparent, attempts""")
                .param("max", settings.maxAttempts()).param("limit", limit).param("lease", seconds(settings.lease()))
                .query(Claim.class).list();
    }

    /** Only the try that still holds the claim writes: a late one finds a newer number, or the inquiry closed. */
    void resolved(Claim claim, String result) {
        jdbc.sql("""
                UPDATE inquiries SET state = 'resolved', result = ?, leased_until = NULL
                WHERE id = ? AND state = 'open' AND attempts = ?""")
                .params(result, claim.id(), claim.attempts()).update();
    }

    /** Asked again later, twice as long after each try, or given up after the last. Returns whether it was given up. */
    boolean failed(Claim claim, String error) {
        if (claim.attempts() >= settings.maxAttempts()) {
            return jdbc.sql("""
                    UPDATE inquiries SET state = 'gave_up', result = ?, leased_until = NULL
                    WHERE id = ? AND state = 'open' AND attempts = ?""")
                    .params(error, claim.id(), claim.attempts()).update() == 1;
        }
        var wait = settings.backoff().multipliedBy(1L << Math.min(claim.attempts() - 1, 20));
        jdbc.sql("""
                UPDATE inquiries SET result = ?, leased_until = NULL, next_at = now() + make_interval(secs => ?)
                WHERE id = ? AND state = 'open' AND attempts = ?""")
                .params(error, seconds(wait), claim.id(), claim.attempts()).update();
        return false;
    }

    /** {@code state} null: all of them. */
    public Page<View> page(String state, String cursor, int limit) {
        record Row(long id, String reference, String paymentIntentId, String merchantId, long amount, String currency,
                   String state, int attempts, Instant nextAt, String result, Instant openedAt) {
        }
        var rows = jdbc.sql("""
                SELECT id, reference, payment_intent_id, merchant_id, amount, currency, state, attempts,
                       CASE WHEN state = 'open' THEN next_at END AS next_at, result, opened_at
                FROM inquiries WHERE id < :before AND (cast(:state AS text) IS NULL OR state = :state)
                ORDER BY id DESC LIMIT :limit""")
                .param("before", Cursor.before("inquiries", cursor)).param("state", state).param("limit", limit + 1)
                .query(Row.class).list();
        var page = Page.of(rows, limit, last -> Cursor.of("inquiries", last.id()));
        return new Page<>(page.items().stream().map(r -> new View(r.reference(), r.paymentIntentId(), r.merchantId(),
                r.amount(), r.currency(), r.state(), r.attempts(), settings.maxAttempts(), r.nextAt(), r.result(),
                r.openedAt())).toList(), page.nextCursor());
    }

    /** The newest inquiry about a payment, if there was one. */
    public Optional<Progress> ofPayment(String merchantId, String paymentIntentId) {
        return jdbc.sql("""
                SELECT state, CASE WHEN state <> 'open' OR leased_until > now() THEN attempts ELSE attempts + 1 END AS attempt,
                       :max AS max_attempts, next_at, result
                FROM inquiries WHERE payment_intent_id = :intent AND merchant_id = :merchant ORDER BY id DESC LIMIT 1""")
                .param("max", settings.maxAttempts()).param("intent", paymentIntentId).param("merchant", merchantId)
                .query(Progress.class).optional();
    }

    private static double seconds(Duration duration) {
        return duration.toMillis() / 1000.0;
    }
}
