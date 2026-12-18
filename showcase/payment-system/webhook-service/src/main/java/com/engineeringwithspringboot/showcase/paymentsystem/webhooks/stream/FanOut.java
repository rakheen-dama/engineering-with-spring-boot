package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.stream;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Turns one event into one stored delivery per endpoint of its merchant. */
@Component
class FanOut {

    private final JdbcClient jdbc;

    FanOut(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Stores the event and its deliveries together. An event stored before is left alone, whoever has registered
     * since: reading the stream again from its start tells no one anything new. Returns how many deliveries it made.
     */
    @Transactional
    public int store(WebhookEvent event, String payload, String merchantId, String traceparent) {
        int isNew = jdbc.sql("""
                INSERT INTO events (id, merchant_id, payment_intent, type, payload, traceparent)
                VALUES (:id, :merchant, :payment, :type, :payload, :traceparent) ON CONFLICT (id) DO NOTHING""")
                .param("id", event.id()).param("merchant", merchantId).param("payment", event.data().object().id())
                .param("type", event.type()).param("payload", payload).param("traceparent", traceparent).update();
        if (isNew == 0) {
            return 0;
        }
        // FOR SHARE: an endpoint being deleted is either gone already or waits for these deliveries, and ends them.
        return jdbc.sql("""
                INSERT INTO deliveries (event_id, endpoint_id, merchant_id)
                SELECT :event, id, merchant_id FROM endpoints
                WHERE merchant_id = :merchant AND deleted_at IS NULL FOR SHARE""")
                .param("event", event.id()).param("merchant", merchantId).update();
    }
}
