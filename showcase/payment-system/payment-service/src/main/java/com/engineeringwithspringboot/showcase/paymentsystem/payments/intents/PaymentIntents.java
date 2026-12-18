package com.engineeringwithspringboot.showcase.paymentsystem.payments.intents;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.TraceContexts;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The intents' rows. Every change is one conditional UPDATE: the row's lock puts two requests in a line, and the second
 * finds the status already changed. The change stream turns each UPDATE into one history row, so none is spare.
 */
@Repository
public class PaymentIntents {

    private static final String COLUMNS =
            "id, merchant_id, amount, currency, description, status, last_error, created_at, updated_at";

    /** A line of the payments list: the intent, its latest attempt's card and how many attempts there were. */
    public record Listed(String id, long amount, String currency, String description, String status, String lastError,
                         String cardBrand, String cardLast4, int attempts, Instant createdAt, Instant updatedAt) {
    }

    public record Page(List<Listed> items, String nextCursor) {
    }

    private final JdbcClient jdbc;
    private final TraceContexts traces;

    PaymentIntents(JdbcClient jdbc, TraceContexts traces) {
        this.jdbc = jdbc;
        this.traces = traces;
    }

    public void create(String id, String merchantId, long amount, String currency, String description) {
        jdbc.sql("""
                INSERT INTO payment_intents (id, merchant_id, amount, currency, description, status, traceparent,
                                             created_at, updated_at)
                SELECT :id, :merchant, :amount, :currency, :description, 'requires_payment_method', :trace, t, t
                FROM clock_timestamp() AS t""")
                .param("id", id).param("merchant", merchantId).param("amount", amount).param("currency", currency)
                .param("description", description).param("trace", traces.current()).update();
    }

    public Optional<PaymentIntent> find(String merchantId, String id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM payment_intents WHERE id = :id AND merchant_id = :merchant")
                .param("id", id).param("merchant", merchantId).query(PaymentIntent.class).optional();
    }

    /** Claims the intent for one attempt. Empty: it doesn't await a card (or isn't this merchant's). */
    public Optional<PaymentIntent> startCharge(String merchantId, String id) {
        return move(merchantId, id, PaymentIntent.PROCESSING);
    }

    /** Empty: it doesn't await a card (or isn't this merchant's). */
    public Optional<PaymentIntent> cancel(String merchantId, String id) {
        return move(merchantId, id, PaymentIntent.CANCELED);
    }

    private Optional<PaymentIntent> move(String merchantId, String id, String to) {
        return jdbc.sql("""
                UPDATE payment_intents
                SET status = :to, last_error = NULL, traceparent = :trace, updated_at = clock_timestamp()
                WHERE id = :id AND merchant_id = :merchant AND status = 'requires_payment_method'
                RETURNING\s""" + COLUMNS)
                .param("to", to).param("trace", traces.current()).param("id", id).param("merchant", merchantId)
                .query(PaymentIntent.class).optional();
    }

    /** The attempt is settled: the intent follows it, in the same transaction. */
    public boolean endCharge(String id, String to, String lastError) {
        return jdbc.sql("""
                UPDATE payment_intents
                SET status = :to, last_error = :error, traceparent = coalesce(:trace, traceparent),
                    updated_at = clock_timestamp()
                WHERE id = :id AND status = 'processing'""")
                .param("to", to).param("error", lastError).param("trace", traces.current()).param("id", id)
                .update() == 1;
    }

    /** Newest first, from the place the page before ended: a payment made meanwhile moves nothing. */
    public Page page(String merchantId, String status, String cursor, int limit) {
        var from = cursor == null ? null : Cursor.parse(cursor);
        var query = jdbc.sql("""
                SELECT i.id, i.amount, i.currency, i.description, i.status, i.last_error, i.created_at, i.updated_at,
                       latest.card_brand, latest.card_last4,
                       (SELECT count(*) FROM transactions t WHERE t.payment_intent_id = i.id) AS attempts
                FROM payment_intents i
                LEFT JOIN LATERAL (SELECT card_brand, card_last4 FROM transactions t WHERE t.payment_intent_id = i.id
                                   ORDER BY t.created_at DESC LIMIT 1) latest ON true
                WHERE i.merchant_id = :merchant"""
                        + (status == null ? "" : " AND i.status = :status")
                        + (from == null ? "" : " AND (i.created_at, i.id) < (:at, :id)")
                        + " ORDER BY i.created_at DESC, i.id DESC LIMIT :limit")
                .param("merchant", merchantId).param("limit", limit + 1);
        if (status != null) {
            query = query.param("status", status);
        }
        if (from != null) {
            query = query.param("at", from.createdAt()).param("id", from.id());
        }
        var items = query.query(Listed.class).list();
        if (items.size() <= limit) {
            return new Page(items, null);
        }
        var page = items.subList(0, limit);
        return new Page(page, Cursor.after(page.getLast().createdAt(), page.getLast().id()).text());
    }
}
