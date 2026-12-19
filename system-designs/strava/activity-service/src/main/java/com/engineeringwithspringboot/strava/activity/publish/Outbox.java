package com.engineeringwithspringboot.strava.activity.publish;

import com.engineeringwithspringboot.strava.activity.trace.TraceContexts;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Writes an event next to the change it describes, in the same transaction; {@link OutboxRelay} sends it. */
@Component
public class Outbox {

    private final JsonMapper json;
    private final TraceContexts traces;

    Outbox(JsonMapper json, TraceContexts traces) {
        this.json = json;
        this.traces = traces;
    }

    public void add(JdbcClient db, String topic, String key, Object event) {
        db.sql("INSERT INTO outbox (topic, key, payload, traceparent) VALUES (:topic, :key, :payload, :traceparent)")
                .param("topic", topic).param("key", key).param("payload", json.writeValueAsString(event))
                .param("traceparent", traces.current()).update();
    }
}
