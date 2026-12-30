package com.engineeringwithspringboot.uber.ride.publish;

import com.engineeringwithspringboot.uber.ride.trace.TraceContexts;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Writes an event next to the change it describes, in the same transaction; {@link OutboxRelay} sends it. */
@Component
public class Outbox {

    private final JdbcClient db;
    private final JsonMapper json;
    private final TraceContexts traces;

    Outbox(JdbcClient db, JsonMapper json, TraceContexts traces) {
        this.db = db;
        this.json = json;
        this.traces = traces;
    }

    public void add(String topic, String key, Object event) {
        db.sql("INSERT INTO outbox (topic, key, payload, traceparent) VALUES (?, ?, ?, ?)")
                .params(topic, key, json.writeValueAsString(event), traces.current()).update();
    }
}
