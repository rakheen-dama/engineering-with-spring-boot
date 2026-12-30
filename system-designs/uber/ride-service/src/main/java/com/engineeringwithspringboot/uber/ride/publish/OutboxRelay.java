package com.engineeringwithspringboot.uber.ride.publish;

import com.engineeringwithspringboot.uber.ride.trace.TraceContexts;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends the outbox's rows to Kafka, oldest first, and deletes them in the same transaction: at least once (a crash
 * between the send and the commit sends them again). One relay at a time across instances (a transaction-scoped
 * advisory lock). The deep treatment is in engineering-patterns/multi-step-processes and system-designs/webhooks.
 */
@Component
class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH = 500;

    record Row(long id, String topic, String key, String payload, String traceparent) {
    }

    private final JdbcClient db;
    private final TransactionTemplate transaction;
    private final KafkaTemplate<String, String> kafka;
    private final TraceContexts traces;

    OutboxRelay(JdbcClient db, TransactionTemplate transaction, KafkaTemplate<String, String> kafka,
                TraceContexts traces) {
        this.db = db;
        this.transaction = transaction;
        this.kafka = kafka;
        this.traces = traces;
    }

    @Scheduled(fixedDelayString = "${rides.relay-interval}")
    void relay() {
        try {
            while (batch() == BATCH) {
                // there may be more
            }
        } catch (RuntimeException e) {
            log.warn("outbox relay failed; its rows stay and are sent again: {}", e.toString());
        }
    }

    private int batch() {
        return transaction.execute(tx -> {
            if (!db.sql("SELECT pg_try_advisory_xact_lock(hashtext('ride-outbox-relay'))")
                    .query(Boolean.class).single()) {
                return 0;
            }
            var rows = db.sql("SELECT id, topic, key, payload, traceparent FROM outbox ORDER BY id LIMIT ?")
                    .param(BATCH).query(Row.class).list();
            var sends = new ArrayList<CompletableFuture<?>>();
            for (var row : rows) {
                traces.continueTrace(row.traceparent(), "outbox relay",
                        () -> sends.add(kafka.send(row.topic(), row.key(), row.payload())));
            }
            await(sends);
            if (!rows.isEmpty()) {
                db.sql("DELETE FROM outbox WHERE id = ANY(?)")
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
