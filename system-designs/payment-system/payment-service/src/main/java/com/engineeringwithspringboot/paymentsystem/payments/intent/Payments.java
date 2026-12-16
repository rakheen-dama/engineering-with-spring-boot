package com.engineeringwithspringboot.paymentsystem.payments.intent;

import com.engineeringwithspringboot.paymentsystem.payments.audit.AuditTrail;
import com.engineeringwithspringboot.paymentsystem.payments.trace.TraceContexts;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The intents and their transactions, which always change together (one transaction moves both). Every status change
 * goes through here, and here calls the audit trail (episode 6).
 */
@Repository
public class Payments {

    private final JdbcClient jdbc;
    private final AuditTrail audit;
    private final InstantSource clock;
    private final TraceContexts traces;

    Payments(JdbcClient jdbc, AuditTrail audit, InstantSource clock, TraceContexts traces) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
        this.traces = traces;
    }

    // ── Intents ─────────────────────────────────────────────────────────

    public PaymentIntent createIntent(String id, String merchantId, long amount, String currency, String description) {
        var now = clock.instant();
        jdbc.sql("""
                INSERT INTO payment_intents (id, merchant_id, amount, currency, description, status, traceparent,
                                             created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, merchantId, amount, currency, description, PaymentIntent.REQUIRES_PAYMENT_METHOD,
                        traces.current(), ts(now), ts(now))
                .update();
        audit.record(id, "payment_intent", id, PaymentIntent.REQUIRES_PAYMENT_METHOD);
        return new PaymentIntent(id, merchantId, amount, currency, description, PaymentIntent.REQUIRES_PAYMENT_METHOD,
                null, now, now);
    }

    public Optional<PaymentIntent> intent(String merchantId, String id) {
        return jdbc.sql("SELECT * FROM payment_intents WHERE id = ? AND merchant_id = ?").params(id, merchantId)
                .query(Payments::intent).optional();
    }

    public Optional<PaymentIntent> intent(String id) {
        return jdbc.sql("SELECT * FROM payment_intents WHERE id = ?").param(id).query(Payments::intent).optional();
    }

    /**
     * Moves the intent to {@code to} only if it is in {@code from} now: one statement, so two requests can't both
     * see {@code from} and both proceed. False if it wasn't (or doesn't exist).
     */
    public boolean moveIntent(String id, String from, String to, String lastError) {
        int rows = jdbc.sql("""
                UPDATE payment_intents SET status = ?, last_error = ?, traceparent = coalesce(?, traceparent), updated_at = ?
                WHERE id = ? AND status = ?""")
                .params(to, lastError, traces.current(), ts(clock.instant()), id, from).update();
        if (rows == 1) {
            audit.record(id, "payment_intent", id, to);
        }
        return rows == 1;
    }

    /** Sets the status whatever it is now: correct only if the caller already knows it may (see moveIntent). */
    public void setIntent(String id, String to, String lastError) {
        jdbc.sql("UPDATE payment_intents SET status = ?, last_error = ?, traceparent = coalesce(?, traceparent), updated_at = ? WHERE id = ?")
                .params(to, lastError, traces.current(), ts(clock.instant()), id).update();
        audit.record(id, "payment_intent", id, to);
    }

    // ── Transactions ────────────────────────────────────────────────────

    public Transaction insertTransaction(String id, PaymentIntent intent, String cardToken, String cardLast4,
                                         String traceparent) {
        var now = clock.instant();
        var tx = new Transaction(id, intent.id(), intent.merchantId(), "charge", intent.amount(),
                intent.currency(), Transaction.PENDING, cardToken, cardLast4, null, null, null, traceparent, now, now);
        jdbc.sql("""
                INSERT INTO transactions (id, payment_intent_id, merchant_id, type, amount, currency, status, card_token,
                                          card_last4, traceparent, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(tx.id(), tx.paymentIntentId(), tx.merchantId(), tx.type(), tx.amount(), tx.currency(),
                        tx.status(), cardToken, cardLast4, traceparent, ts(now), ts(now))
                .update();
        audit.record(intent.id(), "transaction", tx.id(), Transaction.PENDING);
        return tx;
    }

    /**
     * Records an outcome, only while the transaction's outcome is still open ({@code pending} or {@code unknown}):
     * whoever settles it first (the charge itself, an inquiry, the settlement file) wins, and a later answer changes
     * nothing. False if it was already settled.
     */
    public boolean settleTransaction(Transaction tx, String status, String cardToken, String cardLast4, String authCode,
                                     String declineCode, String resolvedBy) {
        int rows = jdbc.sql("""
                UPDATE transactions SET status = ?, card_token = coalesce(?, card_token),
                       card_last4 = coalesce(?, card_last4), auth_code = ?, decline_code = ?, resolved_by = ?,
                       updated_at = ?
                WHERE id = ? AND status IN ('pending', 'unknown')""")
                .params(status, cardToken, cardLast4, authCode, declineCode, resolvedBy, ts(clock.instant()), tx.id())
                .update();
        if (rows == 1) {
            audit.record(tx.paymentIntentId(), "transaction", tx.id(), status);
        }
        return rows == 1;
    }

    /** {@code pending} → {@code unknown}: we asked and got no answer (episode 7). */
    public boolean markUnknown(Transaction tx, String cardToken, String cardLast4) {
        int rows = jdbc.sql("""
                UPDATE transactions SET status = 'unknown', card_token = coalesce(?, card_token),
                       card_last4 = coalesce(?, card_last4), updated_at = ?
                WHERE id = ? AND status = 'pending'""")
                .params(cardToken, cardLast4, ts(clock.instant()), tx.id()).update();
        if (rows == 1) {
            audit.record(tx.paymentIntentId(), "transaction", tx.id(), Transaction.UNKNOWN);
        }
        return rows == 1;
    }

    public Optional<Transaction> transaction(String id) {
        return jdbc.sql("SELECT * FROM transactions WHERE id = ?").param(id).query(Payments::transaction).optional();
    }

    public List<Transaction> transactions(String paymentIntentId) {
        return jdbc.sql("SELECT * FROM transactions WHERE payment_intent_id = ? ORDER BY created_at, id")
                .param(paymentIntentId).query(Payments::transaction).list();
    }

    // ── Rows ────────────────────────────────────────────────────────────

    private static PaymentIntent intent(ResultSet rs, int row) throws SQLException {
        return new PaymentIntent(rs.getString("id"), rs.getString("merchant_id"), rs.getLong("amount"),
                rs.getString("currency"), rs.getString("description"), rs.getString("status"),
                rs.getString("last_error"), instant(rs, "created_at"), instant(rs, "updated_at"));
    }

    private static Transaction transaction(ResultSet rs, int row) throws SQLException {
        return new Transaction(rs.getString("id"), rs.getString("payment_intent_id"), rs.getString("merchant_id"),
                rs.getString("type"), rs.getLong("amount"), rs.getString("currency"), rs.getString("status"),
                rs.getString("card_token"), rs.getString("card_last4"), rs.getString("auth_code"),
                rs.getString("decline_code"), rs.getString("resolved_by"), rs.getString("traceparent"),
                instant(rs, "created_at"), instant(rs, "updated_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        var ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }

    private static java.sql.Timestamp ts(Instant instant) {
        return java.sql.Timestamp.from(instant);
    }
}
