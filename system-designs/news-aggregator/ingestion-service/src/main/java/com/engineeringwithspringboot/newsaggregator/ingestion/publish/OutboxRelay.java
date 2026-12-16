package com.engineeringwithspringboot.newsaggregator.ingestion.publish;

import com.engineeringwithspringboot.newsaggregator.ingestion.trace.TraceContexts;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sends unsent outbox rows to Kafka, oldest first, and marks them sent in the same transaction: at least once (a crash
 * between the send and the commit sends a row again, which the consumers' version check makes harmless). One relay at a
 * time across instances (a transaction-scoped advisory lock), so an article's versions reach Kafka in the order they
 * were written. The price of that order: a row that can never be sent would hold up every row behind it, so nothing
 * that can't be sent gets in (the RSS parser bounds every field, so an event stays a few kilobytes; the topic is
 * fixed). A real system would also alert on an old unsent row. The deep treatment of the outbox is in
 * multi-step-processes and webhooks.
 */
@Component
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

    @Scheduled(fixedDelayString = "${ingestion.relay-interval-ms:100}")
    @Transactional
    public void relay() {
        if (!jdbc.sql("SELECT pg_try_advisory_xact_lock(hashtext('ingestion-outbox-relay'))")
                .query(Boolean.class).single()) {
            return;
        }
        var rows = jdbc.sql("""
                SELECT id, topic, key, payload, traceparent FROM outbox
                WHERE sent_at IS NULL ORDER BY id LIMIT 100 FOR UPDATE""")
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
