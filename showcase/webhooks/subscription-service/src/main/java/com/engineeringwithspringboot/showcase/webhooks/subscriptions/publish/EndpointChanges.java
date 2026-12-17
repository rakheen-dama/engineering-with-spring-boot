package com.engineeringwithspringboot.showcase.webhooks.subscriptions.publish;

import com.engineeringwithspringboot.showcase.webhooks.subscriptions.EndpointSnapshot;
import com.engineeringwithspringboot.showcase.webhooks.subscriptions.SubscriptionProperties;
import com.engineeringwithspringboot.showcase.webhooks.subscriptions.trace.TraceContexts;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes an endpoint's new snapshot through the outbox, in the transaction that changed it: delivery-service's
 * copy can lag behind this database, but it never misses a change.
 */
@Component
public class EndpointChanges {

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final SubscriptionProperties properties;
    private final TraceContexts traces;

    EndpointChanges(JdbcClient jdbc, JsonMapper json, SubscriptionProperties properties, TraceContexts traces) {
        this.jdbc = jdbc;
        this.json = json;
        this.properties = properties;
        this.traces = traces;
    }

    /** Must run inside the transaction that made the change. */
    public void publish(EndpointSnapshot snapshot) {
        jdbc.sql("INSERT INTO outbox (topic, key, payload, traceparent) VALUES (:topic, :key, :payload, :trace)")
                .param("topic", properties.topic()).param("key", snapshot.id().toString())
                .param("payload", json.writeValueAsString(snapshot)).param("trace", traces.current())
                .update();
    }
}
