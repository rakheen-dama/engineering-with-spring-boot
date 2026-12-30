package com.engineeringwithspringboot.showcase.uber.ride.events;

import com.engineeringwithspringboot.showcase.uber.ride.support.TraceContexts;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes an event next to the change it tells of, in the same transaction: it is sent if, and only if, the change was made, and
 * whether Kafka is there makes no difference to the request. {@link OutboxRelay} sends it. Whoever writes about a ride or a
 * driver has locked its row, so the ids of events with one key are in the order of the changes.
 */
@Component
class Outbox {

    private final JdbcClient db;
    private final JsonMapper json;
    private final TraceContexts traces;

    Outbox(JdbcClient db, JsonMapper json, TraceContexts traces) {
        this.db = db;
        this.json = json;
        this.traces = traces;
    }

    void add(String topic, String key, Object event) {
        db.sql("INSERT INTO outbox (topic, key, payload, traceparent) VALUES (:topic, :key, :payload, :traceparent)")
                .param("topic", topic).param("key", key).param("payload", json.writeValueAsString(event))
                .param("traceparent", traces.current()).update();
    }
}
