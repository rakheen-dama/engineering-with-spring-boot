package com.engineeringwithspringboot.strava.activity.publish;

import com.engineeringwithspringboot.strava.activity.shard.Shard;
import com.engineeringwithspringboot.strava.activity.shard.Shards;
import com.engineeringwithspringboot.strava.activity.trace.TraceContexts;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Sends each shard's outbox rows to Kafka, oldest first, and deletes them in the same transaction: at least once (a
 * crash between the send and the commit sends them again; every event carries its version). One relay at a time per
 * shard, across instances (a transaction-scoped advisory lock). The deep treatment of the outbox is in
 * engineering-patterns/multi-step-processes and system-designs/webhooks.
 */
@Component
class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH = 500;
    private static final int BATCHES_PER_TURN = 10;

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

    @Scheduled(fixedDelayString = "${activity.relay-interval}")
    void relay() {
        for (var shard : shards.all()) {
            try {
                // A full batch means that there may be more; but after a few, the next shard gets its turn.
                for (int batches = 1; relay(shard) == BATCH && batches < BATCHES_PER_TURN; batches++) {
                }
            } catch (RuntimeException e) {
                log.warn("outbox relay of shard {} failed; its rows stay and are sent again: {}", shard.index(),
                        e.toString());
            }
        }
    }

    private int relay(Shard shard) {
        return shard.inTransaction(() -> {
            if (!shard.db().sql("SELECT pg_try_advisory_xact_lock(hashtext('activity-outbox-relay'))")
                    .query(Boolean.class).single()) {
                return 0;
            }
            var rows = shard.db().sql("SELECT id, topic, key, payload, traceparent FROM outbox ORDER BY id LIMIT ?")
                    .param(BATCH).query(Row.class).list();
            var sends = new ArrayList<CompletableFuture<?>>();
            for (var row : rows) {
                traces.continueTrace(row.traceparent(), "outbox relay",
                        () -> sends.add(kafka.send(row.topic(), row.key(), row.payload())));
            }
            await(sends);
            if (!rows.isEmpty()) {
                shard.db().sql("DELETE FROM outbox WHERE id = ANY(?)")
                        .params((Object) rows.stream().map(Row::id).toArray(Long[]::new)).update();
            }
            return rows.size();
        });
    }

    private static void await(List<CompletableFuture<?>> sends) {
        try {
            CompletableFuture.allOf(sends.toArray(CompletableFuture[]::new)).get(6, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        } catch (Exception e) {
            throw new IllegalStateException("Kafka did not take the batch", e);
        }
    }
}
