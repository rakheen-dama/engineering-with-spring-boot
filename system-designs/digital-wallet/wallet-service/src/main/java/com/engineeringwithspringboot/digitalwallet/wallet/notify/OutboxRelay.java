package com.engineeringwithspringboot.digitalwallet.wallet.notify;

import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shard;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shards;
import com.engineeringwithspringboot.digitalwallet.wallet.trace.TraceContexts;
import java.util.concurrent.TimeUnit;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;

/**
 * Sends each shard's unsent outbox rows to Kafka, oldest first, and marks them sent in the same transaction: at least
 * once (a crash between the send and the commit sends a row again; notification-service keeps one notification per
 * transaction and account). One relay at a time per shard, across instances (a transaction-scoped advisory lock).
 * The deep treatment of the outbox is in multi-step-processes and webhooks.
 */
@Component
class OutboxRelay {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(OutboxRelay.class);

    record Row(long id, String topic, String key, String payload, String traceparent) {
    }

    private final Shards shards;
    private final KafkaTemplate<String, String> kafka;
    private final TraceContexts traces;

    OutboxRelay(Shards shards, KafkaTemplate<String, String> kafka, TraceContexts traces) {
        this.shards = shards;
        this.kafka = kafka;
        this.traces = traces;
    }

    @Scheduled(fixedDelayString = "${wallet.relay-interval}")
    void relay() {
        for (var shard : shards.all()) {
            try {
                relay(shard);           // its own transaction: a failed batch rolls back and is sent next time
            } catch (RuntimeException e) {
                log.warn("outbox relay of shard {} failed; the others go on, this one retries", shard.index(), e);
            }
        }
    }

    private void relay(Shard shard) {
        shard.inTransaction(Isolation.READ_COMMITTED, () -> {
            if (!shard.db().sql("SELECT pg_try_advisory_xact_lock(hashtext('wallet-outbox-relay'))")
                    .query(Boolean.class).single()) {
                return null;
            }
            var rows = shard.db().sql("""
                    SELECT id, topic, key, payload, traceparent FROM outbox
                    WHERE sent_at IS NULL ORDER BY id LIMIT 100""").query(Row.class).list();
            for (var row : rows) {
                traces.continueTrace(row.traceparent(), "outbox relay", () -> send(row));
                shard.db().sql("UPDATE outbox SET sent_at = now() WHERE id = :id").param("id", row.id()).update();
            }
            return null;
        });
    }

    private void send(Row row) {
        try {
            kafka.send(row.topic(), row.key(), row.payload()).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("outbox row " + row.id() + " not sent; retried on the next run", e);
        }
    }
}
