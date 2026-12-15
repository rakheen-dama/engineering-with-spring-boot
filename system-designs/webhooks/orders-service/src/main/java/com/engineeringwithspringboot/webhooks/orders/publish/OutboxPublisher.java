package com.engineeringwithspringboot.webhooks.orders.publish;

import com.engineeringwithspringboot.webhooks.orders.OrderEvent;
import com.engineeringwithspringboot.webhooks.orders.trace.TraceContexts;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 2. The event is a row in the {@code outbox} table, written in the same transaction as the order:
 * both happen or neither does. {@link OutboxRelay} sends it to Kafka afterwards, at least once.
 */
@Component
@ConditionalOnProperty(name = "orders.publish", havingValue = "outbox", matchIfMissing = true)
class OutboxPublisher implements EventPublisher {

    private final JdbcClient jdbc;
    private final OrderTopics topics;
    private final TraceContexts traces;

    OutboxPublisher(JdbcClient jdbc, OrderTopics topics, TraceContexts traces) {
        this.jdbc = jdbc;
        this.topics = topics;
        this.traces = traces;
    }

    @Override
    public void inTransaction(OrderEvent event, String payload) {
        jdbc.sql("INSERT INTO outbox (topic, key, payload, traceparent) VALUES (:topic, :key, :payload, :trace)")
                .param("topic", topics.events()).param("key", event.data().orderId().toString())
                .param("payload", payload).param("trace", traces.current())
                .update();
    }

    @Override
    public void afterCommit(OrderEvent event, String payload) {
        // nothing: the relay picks the row up
    }
}
