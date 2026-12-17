package com.engineeringwithspringboot.showcase.webhooks.orders.publish;

import com.engineeringwithspringboot.showcase.webhooks.orders.trace.TraceContexts;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The event is a row in the {@code outbox} table, written in the transaction that changed the order: both happen
 * or neither does. {@link OutboxRelay} sends it to Kafka afterwards, at least once. The request's trace travels
 * with the row, so one trace runs from the HTTP request to the webhook attempt.
 */
@Component
public class Outbox {

    private final JdbcClient jdbc;
    private final OrderTopics topics;
    private final TraceContexts traces;

    Outbox(JdbcClient jdbc, OrderTopics topics, TraceContexts traces) {
        this.jdbc = jdbc;
        this.topics = topics;
        this.traces = traces;
    }

    /** Must run inside the transaction that changed the order. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void add(String key, String payload) {
        jdbc.sql("INSERT INTO outbox (topic, key, payload, traceparent) VALUES (:topic, :key, :payload, :trace)")
                .param("topic", topics.events()).param("key", key)
                .param("payload", payload).param("trace", traces.current())
                .update();
    }
}
