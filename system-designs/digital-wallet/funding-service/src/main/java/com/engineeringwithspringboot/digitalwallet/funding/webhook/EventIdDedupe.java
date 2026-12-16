package com.engineeringwithspringboot.digitalwallet.funding.webhook;

import com.engineeringwithspringboot.digitalwallet.funding.topup.TopUp;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 8's second ❌ option, the source's: deduplicate by the event's id (and use it as the credit's key). A
 * redelivered event is caught. But Stripe's docs say that sometimes one change produces two separate events, with
 * two ids: each passes this check and credits the wallet.
 */
public class EventIdDedupe implements EventDedupe {

    private final JdbcClient db;

    public EventIdDedupe(JdbcClient db) {
        this.db = db;
    }

    @Override
    public boolean handledBefore(String eventId) {
        return db.sql("SELECT count(*) FROM network_events WHERE event_id = :id").param("id", eventId)
                .query(Long.class).single() > 0;
    }

    @Override
    public String creditKey(String eventId, TopUp topUp) {
        return "event:" + eventId;
    }

    @Override
    public void handled(String eventId, String type, String objectId) {
        db.sql("INSERT INTO network_events (event_id, type, object_id) VALUES (:id, :type, :object) ON CONFLICT DO NOTHING")
                .param("id", eventId).param("type", type).param("object", objectId).update();
    }
}
