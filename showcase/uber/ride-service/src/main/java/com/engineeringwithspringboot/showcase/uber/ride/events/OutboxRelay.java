package com.engineeringwithspringboot.showcase.uber.ride.events;

import com.engineeringwithspringboot.showcase.uber.ride.support.DatabaseLog;
import com.engineeringwithspringboot.showcase.uber.ride.support.TraceContexts;
import com.engineeringwithspringboot.showcase.uber.ride.support.Transactions;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Sends the outbox to Kafka, oldest first, and deletes a batch in the transaction that read it once Kafka has taken all of it:
 * at least once. One relay at a time across instances.
 */
@Component
class OutboxRelay {

    static final int BATCH = 500;
    private static final int SECONDS = 6;                  // a send gives up after 5 (delivery.timeout.ms)

    record Row(long id, String topic, String key, String payload, String traceparent) {
    }

    /** Takes the transaction back: the rows stay. */
    private static final class NotTaken extends RuntimeException {
        NotTaken(Throwable cause) {
            super(cause);
        }
    }

    private final JdbcClient db;
    private final Transactions transactions;
    private final KafkaTemplate<String, String> kafka;
    private final Topics topics;
    private final Broker broker;
    private final TraceContexts traces;
    private final DatabaseLog log;

    OutboxRelay(JdbcClient db, Transactions transactions, KafkaTemplate<String, String> kafka, Topics topics, Broker broker,
                TraceContexts traces, DatabaseLog log) {
        this.db = db;
        this.transactions = transactions;
        this.kafka = kafka;
        this.topics = topics;
        this.broker = broker;
        this.traces = traces;
        this.log = log;
    }

    @Scheduled(fixedDelayString = "${ride.jobs.relay-every}")
    void run() {
        log.round("sending events", () -> {
            boolean more = db.sql("SELECT EXISTS (SELECT FROM outbox)").query(Boolean.class).single();
            while (more) {
                more = ready() && batch();
            }
        });
    }

    private boolean ready() {
        if (!topics.declared()) {
            return false;
        }
        boolean ready = broker.ready();
        if (!ready && broker.topicMissing()) {
            topics.lost();
        }
        return ready;
    }

    /** Whether there may be more to send at once. */
    private boolean batch() {
        try {
            return transactions.run(() -> {
                if (!db.sql("SELECT pg_try_advisory_xact_lock(hashtext('ride-outbox-relay'))").query(Boolean.class).single()) {
                    return false;                          // another instance is at it
                }
                var rows = db.sql("SELECT id, topic, key, payload, traceparent FROM outbox ORDER BY id LIMIT ?").param(BATCH)
                        .query(Row.class).list();
                send(rows);
                db.sql("DELETE FROM outbox WHERE id = ANY(:sent::bigint[])")
                        .param("sent", rows.stream().map(Row::id).toArray(Long[]::new)).update();
                return rows.size() == BATCH;
            });
        } catch (NotTaken e) {
            broker.failed(e.getCause());
            return false;
        }
    }

    private void send(List<Row> rows) {
        var answers = new ArrayList<CompletableFuture<?>>();
        try {
            for (var row : rows) {
                answers.add(send(row));
            }
            CompletableFuture.allOf(answers.toArray(CompletableFuture[]::new)).get(SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException | KafkaException e) {
            throw new NotTaken(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new NotTaken(e);
        }
    }

    private CompletableFuture<?> send(Row row) {
        var message = new ProducerRecord<>(row.topic(), row.key(), row.payload());
        if (row.traceparent() == null) {
            return kafka.send(message);
        }
        var answer = new ArrayList<CompletableFuture<?>>(1);
        traces.continueTrace(row.traceparent(), "send " + row.topic(), () -> {
            var current = traces.current();
            if (current != null) {
                message.headers().add("traceparent", current.getBytes(StandardCharsets.US_ASCII));
            }
            answer.add(kafka.send(message));
        });
        return answer.getFirst();
    }
}
