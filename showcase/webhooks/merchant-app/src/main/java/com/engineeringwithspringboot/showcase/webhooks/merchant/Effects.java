package com.engineeringwithspringboot.showcase.webhooks.merchant;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * What the merchant does with a verified webhook, in one transaction:
 * <ol>
 *   <li>remember its {@code webhook-id}: a second delivery of the same event is a duplicate and changes nothing
 *       (the platform delivers at least once; lesson episode 7);</li>
 *   <li>mirror the order's status, newer versions only: a retried older event that arrives late doesn't move the
 *       order back (lesson episode 8);</li>
 *   <li>for {@code order.paid}, book the revenue. A payment is an event, not a state: it is booked whatever the
 *       order's version, once per webhook-id.</li>
 * </ol>
 */
@Component
class Effects {

    private final JdbcClient jdbc;
    private final MerchantProperties properties;

    Effects(JdbcClient jdbc, MerchantProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    /**
     * {@code applied}; {@code applied: [payment booked, ]status older than stored (kept vN)} when the order's
     * status was older than what is stored; or {@code duplicate}.
     */
    @Transactional
    String apply(String hook, String webhookId, JsonNode event) {
        if (webhookId != null && !firstTime(hook, webhookId)) {
            return "duplicate";
        }
        var data = event.required("data");
        var accountId = event.required("accountId").asString();
        var orderId = UUID.fromString(data.required("orderId").asString());
        var stored = mirror(accountId, orderId, data.required("status").asString(), data.required("version").asInt());
        boolean paid = "order.paid".equals(event.required("type").asString());
        boolean booked = false;
        if (paid) {
            // Once per account and event: the processed ids are per hook, so an account whose two endpoints both
            // get order.paid would otherwise book it twice (review of #63).
            booked = jdbc.sql("""
                            INSERT INTO ledger (account_id, order_id, amount_cents, webhook_id)
                            VALUES (:account, :order, :amount, :webhook)
                            ON CONFLICT (account_id, webhook_id) DO NOTHING""")
                    .param("account", accountId).param("order", orderId)
                    .param("amount", data.required("amountCents").asLong()).param("webhook", webhookId)
                    .update() == 1;
        }
        if (paid && !booked) {
            return "applied: payment already booked (another hook)";
        }
        if (stored == null) {
            return "applied";
        }
        return "applied: " + (paid ? "payment booked, " : "") + "status older than stored (kept v" + stored + ")";
    }

    /**
     * Remembers the id in the same transaction as the effect. Ids older than the window may be forgotten, so the
     * window must outlast the platform's retries, and the timestamp tolerance must be shorter than it.
     */
    private boolean firstTime(String hook, String webhookId) {
        return jdbc.sql("""
                INSERT INTO processed AS p (hook, webhook_id) VALUES (:hook, :id)
                ON CONFLICT (hook, webhook_id) DO UPDATE SET processed_at = now()
                WHERE p.processed_at < now() - make_interval(secs => :window)
                RETURNING webhook_id""")
                .param("hook", hook).param("id", webhookId)
                .param("window", properties.dedupeWindow().toMillis() / 1000.0)
                .query(String.class).optional().isPresent();
    }

    /** Applies a change only if its version is newer; returns null if it applied, else the stored version. */
    private Integer mirror(String accountId, UUID orderId, String status, int version) {
        var applied = jdbc.sql("""
                INSERT INTO orders_mirror AS m (account_id, order_id, status, version)
                VALUES (:account, :order, :status, :version)
                ON CONFLICT (order_id) DO UPDATE SET status = excluded.status, version = excluded.version,
                    updated_at = now()
                WHERE m.version < excluded.version""")
                .param("account", accountId).param("order", orderId).param("status", status).param("version", version)
                .update();
        if (applied == 1) {
            return null;
        }
        return jdbc.sql("SELECT version FROM orders_mirror WHERE order_id = :order").param("order", orderId)
                .query(Integer.class).single();
    }
}
