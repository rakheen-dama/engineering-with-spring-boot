package com.engineeringwithspringboot.showcase.paymentsystem.payments.charges;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.intents.PaymentIntent;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.TraceContexts;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The attempts' rows. An outcome is recorded only while the row is open, whoever brings it: the first verdict stands.
 * Each change is one UPDATE that also sets whatever else was learnt, because the change stream makes a history row of
 * every UPDATE. The charge's own {@code traceparent} is never replaced.
 */
@Repository
public class Transactions {

    private static final String SELECT = """
            SELECT t.id, t.payment_intent_id, t.merchant_id, t.amount, t.currency, t.status, t.card_brand, t.card_last4,
                   t.card_erased_ms, t.decline_code, t.unknown_reason, t.resolved_by, t.created_at, t.updated_at,
                   k.created_at AS key_used_at, k.replayed_at AS key_replayed_at
            FROM transactions t LEFT JOIN idempotency_keys k ON k.resource_id = t.id
            """;

    record Abandoned(String id, String traceparent) {
    }

    private final JdbcClient jdbc;
    private final TraceContexts traces;

    Transactions(JdbcClient jdbc, TraceContexts traces) {
        this.jdbc = jdbc;
        this.traces = traces;
    }

    void insertPending(String id, PaymentIntent intent, String cardToken) {
        jdbc.sql("""
                INSERT INTO transactions (id, payment_intent_id, merchant_id, amount, currency, status, card_token,
                                          traceparent, created_at, updated_at)
                SELECT :id, :intent, :merchant, :amount, :currency, 'pending', :token, :trace, t, t
                FROM clock_timestamp() AS t""")
                .param("id", id).param("intent", intent.id()).param("merchant", intent.merchantId())
                .param("amount", intent.amount()).param("currency", intent.currency()).param("token", cardToken)
                .param("trace", traces.current()).update();
    }

    public Optional<Transaction> find(String id) {
        return jdbc.sql(SELECT + "WHERE t.id = :id").param("id", id).query(Transaction.class).optional();
    }

    /** Oldest first. */
    public List<Transaction> of(String paymentIntentId) {
        return jdbc.sql(SELECT + "WHERE t.payment_intent_id = :intent ORDER BY t.created_at, t.id")
                .param("intent", paymentIntentId).query(Transaction.class).list();
    }

    /** The intent of the attempt this settled; empty when it was settled before. */
    Optional<String> settle(String id, Verdict verdict) {
        return jdbc.sql("""
                UPDATE transactions
                SET status = :status, resolved_by = :by, auth_code = :auth, decline_code = :decline,
                    card_brand = coalesce(card_brand, :brand), card_last4 = coalesce(card_last4, :last4),
                    card_erased_ms = coalesce(card_erased_ms, :erased), updated_at = clock_timestamp()
                WHERE id = :id AND status IN ('pending', 'unknown')
                RETURNING payment_intent_id""")
                .param("status", verdict.status()).param("by", verdict.resolvedBy()).param("auth", verdict.authCode())
                .param("decline", verdict.declineCode()).param("brand", verdict.cardBrand())
                .param("last4", verdict.cardLast4()).param("erased", verdict.cardErasedMs()).param("id", id)
                .query(String.class).optional();
    }

    boolean noAnswer(String id, Outcome.Card card) {
        return jdbc.sql("""
                UPDATE transactions
                SET status = 'unknown', unknown_reason = 'no_answer', card_brand = :brand, card_last4 = :last4,
                    updated_at = clock_timestamp()
                WHERE id = :id AND status = 'pending'""")
                .param("brand", card == null ? null : card.brand()).param("last4", card == null ? null : card.last4())
                .param("id", id).update() == 1;
    }

    /**
     * Attempts still pending after {@code age}: whoever made them is gone. Rows somebody is recording an outcome on
     * right now are skipped, so this waits for nobody and two instances don't get in each other's way.
     */
    List<Abandoned> abandon(Duration age) {
        return jdbc.sql("""
                UPDATE transactions
                SET status = 'unknown', unknown_reason = 'abandoned', updated_at = clock_timestamp()
                WHERE id IN (SELECT id FROM transactions
                             WHERE status = 'pending' AND created_at < now() - :age * interval '1 ms'
                             ORDER BY created_at LIMIT 500 FOR UPDATE SKIP LOCKED)
                RETURNING id, traceparent""")
                .param("age", age.toMillis()).query(Abandoned.class).list();
    }
}
