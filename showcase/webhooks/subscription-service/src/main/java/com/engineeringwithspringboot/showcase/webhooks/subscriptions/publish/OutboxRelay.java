package com.engineeringwithspringboot.showcase.webhooks.subscriptions.publish;

import com.engineeringwithspringboot.showcase.webhooks.subscriptions.trace.TraceContexts;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sends unsent outbox rows to Kafka and marks them sent (as orders-service's relay does): at least once, in batches
 * of 100 in one transaction, one relay at a time across instances (a transaction-scoped advisory lock). The order
 * matters more here than anywhere: the topic is compacted, and compaction keeps a key's *last* record by offset,
 * not by version. Two relays interleaving batches could leave an endpoint's older snapshot last, and a replica
 * rebuilt from the topic would come back with it. Re-sent rows go again in table order, so the newest stays last.
 */
@Component
class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    record Row(long id, String topic, String key, String payload, String traceparent) {
    }

    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TraceContexts traces;

    private final Duration retention;

    OutboxRelay(JdbcClient jdbc, KafkaTemplate<String, String> kafka, TraceContexts traces,
                @Value("${subscriptions.outbox-retention:7d}") Duration retention) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.traces = traces;
        this.retention = retention;
    }

    @Scheduled(fixedDelayString = "${subscriptions.relay-interval-ms:100}")
    @Transactional
    public void relay() {
        // One relay at a time: the others skip this run. Rows then reach Kafka in table order (see above).
        if (!jdbc.sql("SELECT pg_try_advisory_xact_lock(hashtext('subscriptions-outbox-relay'))").query(Boolean.class).single()) {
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
        if (!rows.isEmpty()) {
            log.debug("outbox relay sent {} rows", rows.size());
        }
    }

    /** Sent rows are kept for {@code subscriptions.outbox-retention}, then deleted. */
    @Scheduled(cron = "${subscriptions.retention-cron:0 20 3 * * *}")
    public void deleteSent() {
        jdbc.sql("DELETE FROM outbox WHERE sent_at < now() - make_interval(secs => :keep)")
                .param("keep", retention.toSeconds()).update();
    }

    private void send(Row row) {
        try {
            kafka.send(row.topic(), row.key(), row.payload()).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("outbox row " + row.id() + " not sent; retried on the next run", e);
        }
    }
}
