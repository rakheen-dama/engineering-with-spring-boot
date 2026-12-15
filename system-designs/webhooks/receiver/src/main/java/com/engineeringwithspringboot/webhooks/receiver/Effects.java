package com.engineeringwithspringboot.webhooks.receiver;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * What the customer does with a verified webhook, in one transaction: remember its id (episode 7), mirror the
 * order's status (episode 8) and, for {@code order.paid}, book the revenue: an effect that must happen once.
 */
@Component
class Effects {

    private final JdbcClient jdbc;
    private final ReceiverProperties properties;

    Effects(JdbcClient jdbc, ReceiverProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    /** "applied", or "duplicate" when this webhook-id was processed within the window. */
    @Transactional
    String apply(String hook, String webhookId, JsonNode event) {
        if (dedupe() && webhookId != null && !firstTime(hook, webhookId)) {
            return "duplicate";
        }
        var data = event.required("data");
        var accountId = event.required("accountId").asString();
        var orderId = UUID.fromString(data.required("orderId").asString());
        mirror(accountId, orderId, data.required("status").asString(), data.required("version").asInt());
        if ("order.paid".equals(event.required("type").asString())) {
            jdbc.sql("INSERT INTO ledger (account_id, order_id, amount_cents, webhook_id) "
                            + "VALUES (:account, :order, :amount, :webhook)")
                    .param("account", accountId).param("order", orderId)
                    .param("amount", data.required("amountCents").asLong()).param("webhook", webhookId)
                    .update();
        }
        return "applied";
    }

    /**
     * ❌ {@code none}: every delivery is processed, so a redelivered {@code order.paid} books the revenue twice.
     * ✅ {@code webhook-id}: the id is inserted in the same transaction as the effect; a second delivery of the same
     * event finds it and does nothing. A webhook without an id can't be recognised, and is applied. Ids older than the window may be forgotten (the timestamp tolerance must be
     * shorter, or a replay could outlive the memory of it).
     */
    private boolean dedupe() {
        return "webhook-id".equals(properties.dedupe());
    }

    private boolean firstTime(String hook, String webhookId) {
        return jdbc.sql("""
                INSERT INTO processed AS p (hook, webhook_id) VALUES (:hook, :id)
                ON CONFLICT (hook, webhook_id) DO UPDATE SET processed_at = now()
                WHERE p.processed_at < now() - make_interval(secs => :window)
                RETURNING webhook_id""")
                .param("hook", hook).param("id", webhookId).param("window", properties.dedupeWindow().toMillis() / 1000.0)
                .query(String.class).optional().isPresent();
    }

    /**
     * ❌ {@code arrival-order}: the last webhook to arrive wins. A retried {@code order.paid} that arrives after
     * {@code order.shipped} moves the order back to PAID. ✅ {@code version-check}: a change applies only if its
     * version is newer than the one stored; older news is acknowledged and ignored.
     */
    private void mirror(String accountId, UUID orderId, String status, int version) {
        var newerOnly = "version-check".equals(properties.apply()) ? "WHERE m.version < excluded.version" : "";
        jdbc.sql("""
                INSERT INTO orders_mirror AS m (account_id, order_id, status, version)
                VALUES (:account, :order, :status, :version)
                ON CONFLICT (order_id) DO UPDATE SET status = excluded.status, version = excluded.version
                """ + newerOnly)
                .param("account", accountId).param("order", orderId).param("status", status).param("version", version)
                .update();
    }
}
