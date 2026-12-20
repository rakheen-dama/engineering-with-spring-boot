package com.engineeringwithspringboot.showcase.strava.activity.events;

import com.engineeringwithspringboot.showcase.strava.activity.shards.Shard;
import com.engineeringwithspringboot.showcase.strava.activity.support.TraceContexts;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes an event next to the change it tells of, in the same transaction: it is sent if, and only if, the change was made,
 * and whether Kafka is there makes no difference to the request. {@link OutboxRelay} sends it.
 */
@Component
public class Outbox {

    private final JsonMapper json;
    private final TraceContexts traces;

    Outbox(JsonMapper json, TraceContexts traces) {
        this.json = json;
        this.traces = traces;
    }

    /**
     * The last thing a transaction does. Rows are sent in the order of their ids, and an id is given out before the commit:
     * the lock lets nobody else write about the same key in between, so no event can be overtaken by a later one.
     */
    public void add(Shard shard, String topic, String key, Object event) {
        shard.lock("outbox|" + topic + "|" + key);
        shard.db().sql("INSERT INTO outbox (topic, key, payload, traceparent) VALUES (:topic, :key, :payload, :traceparent)")
                .param("topic", topic).param("key", key).param("payload", json.writeValueAsString(event))
                .param("traceparent", traces.current()).update();
    }
}
