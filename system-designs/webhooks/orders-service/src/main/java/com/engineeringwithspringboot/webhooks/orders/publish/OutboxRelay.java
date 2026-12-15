package com.engineeringwithspringboot.webhooks.orders.publish;

import com.engineeringwithspringboot.webhooks.orders.trace.TraceContexts;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * ✅ Episode 2. Sends unsent outbox rows to Kafka, oldest first, and marks them sent in the same transaction that
 * locked them ({@code SKIP LOCKED}: several instances share the work). A crash after the send and before the
 * commit sends a row again: downstream, the event id makes that harmless (delivery-service fans out each event once).
 * <p>
 * At least once, in batches of 100 in one transaction: if a send fails, the batch rolls back and the rows already
 * sent go again on the next run, and a row that can never be sent holds up the rows behind it. One relay keeps the
 * table's order; several (SKIP LOCKED) can interleave batches, so a key's events may reach Kafka out of order.
 * Consumers cope: delivery-service fans out each event id once, and receivers apply by version.
 */
@Component
@ConditionalOnProperty(name = "orders.publish", havingValue = "outbox", matchIfMissing = true)
class OutboxRelay {

    record Row(long id, String topic, String key, String payload, String traceparent) {
    }

    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TraceContexts traces;

    OutboxRelay(JdbcClient jdbc, KafkaTemplate<String, String> kafka, TraceContexts traces) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.traces = traces;
    }

    @Scheduled(fixedDelayString = "${orders.relay-interval-ms:100}")
    @Transactional
    public void relay() {
        var rows = jdbc.sql("""
                SELECT id, topic, key, payload, traceparent FROM outbox
                WHERE sent_at IS NULL ORDER BY id LIMIT 100 FOR UPDATE SKIP LOCKED""")
                .query(Row.class).list();
        for (var row : rows) {
            traces.continueTrace(row.traceparent(), "outbox relay", () -> send(row));
            jdbc.sql("UPDATE outbox SET sent_at = now() WHERE id = :id").param("id", row.id()).update();
        }
    }

    private void send(Row row) {
        try {
            kafka.send(row.topic(), row.key(), row.payload()).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("outbox row " + row.id() + " not sent; retried on the next run", e);
        }
    }
}
