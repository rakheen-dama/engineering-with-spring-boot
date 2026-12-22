package com.engineeringwithspringboot.showcase.strava.activity.events;

import com.engineeringwithspringboot.showcase.strava.activity.shards.Shard;
import com.engineeringwithspringboot.showcase.strava.activity.shards.Shards;
import com.engineeringwithspringboot.showcase.strava.activity.support.DatabaseErrors;
import com.engineeringwithspringboot.showcase.strava.activity.support.TraceContexts;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.KafkaException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Sends each shard's outbox to Kafka, oldest first: at least once, and one relay at a time per shard across instances. A batch
 * is one transaction: sent without waiting in between, then deleted up to the first that failed.
 * <p>
 * Never a later one, even if Kafka took it: the one that failed goes again, and the last event of a pair in the compacted topic
 * of friendships must be its newest. It is all that is left of the pair once Kafka has tidied up.
 */
@Component
class OutboxRelay {

    static final int BATCH = 500;
    private static final int BATCHES_PER_TURN = 10;
    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    record Row(long id, String topic, String key, String payload, String traceparent) {
    }

    private final Shards shards;
    private final KafkaTemplate<String, String> kafka;
    private final Broker broker;
    private final TraceContexts traces;

    OutboxRelay(Shards shards, KafkaTemplate<String, String> kafka, Broker broker, TraceContexts traces) {
        this.shards = shards;
        this.kafka = kafka;
        this.broker = broker;
        this.traces = traces;
    }

    @Scheduled(fixedDelayString = "${activity.relay-every}")
    void run() {
        shards.all().forEach(this::turn);
    }

    /** This job asks every shard all the time, so it is the one that says in the log when one goes and when it is back. */
    private void turn(Shard shard) {
        try {
            boolean more = shard.db().sql("SELECT EXISTS (SELECT FROM outbox)").query(Boolean.class).single();
            shard.log().answered();
            for (int batch = 0; more && batch < BATCHES_PER_TURN; batch++) {
                more = broker.ready() && shard.inTransaction(() -> sendBatch(shard));
            }
        } catch (RuntimeException e) {
            if (DatabaseErrors.unavailable(e) || DatabaseErrors.tooSlow(e)) {
                shard.log().failed(e);
            } else {
                log.error("the outbox of {} stays; it is tried again", shard, e);
            }
        }
    }

    /** Whether there may be more to send at once. */
    private boolean sendBatch(Shard shard) {
        if (!shard.db().sql("SELECT pg_try_advisory_xact_lock(hashtext('outbox-relay'))").query(Boolean.class).single()) {
            return false;                                 // another instance is at it
        }
        var rows = shard.db().sql("SELECT id, topic, key, payload, traceparent FROM outbox ORDER BY id LIMIT ?").param(BATCH)
                .query(Row.class).list();
        if (rows.isEmpty()) {
            return false;
        }
        var answers = kafka.execute(producer -> send(producer, rows));
        var sent = new ArrayList<Long>();
        Exception failure = null;
        for (int i = 0; i < answers.size() && failure == null; i++) {
            failure = failure(answers.get(i));
            if (failure == null) {
                sent.add(rows.get(i).id());
            }
        }
        if (!sent.isEmpty()) {
            shard.db().sql("DELETE FROM outbox WHERE id = ANY(:sent::bigint[])").param("sent", sent.toArray(Long[]::new)).update();
        }
        if (failure != null) {
            broker.log().failed(failure);
            return false;
        }
        broker.log().answered();
        return rows.size() == BATCH;
    }

    /** All of them, or up to one that has failed already: each further one could block for as long. */
    private List<Future<RecordMetadata>> send(Producer<String, String> producer, List<Row> rows) {
        var answers = new ArrayList<Future<RecordMetadata>>();
        for (var row : rows) {
            try {
                answers.add(send(producer, row));
            } catch (KafkaException | IllegalStateException e) {            // most failures come as an answer, not these
                answers.add(CompletableFuture.failedFuture(e));
            }
            if (answers.getLast().isDone() && failure(answers.getLast()) != null) {
                break;
            }
        }
        producer.flush();                                 // all have an answer after delivery.timeout.ms at the latest
        return answers;
    }

    private Future<RecordMetadata> send(Producer<String, String> producer, Row row) {
        var message = new ProducerRecord<>(row.topic(), row.key(), row.payload());
        if (row.traceparent() == null) {
            return producer.send(message);
        }
        var answer = new AtomicReference<Future<RecordMetadata>>();
        traces.continueTrace(row.traceparent(), "send " + row.topic(), () -> {
            var current = traces.current();
            if (current != null) {
                message.headers().add("traceparent", current.getBytes(StandardCharsets.US_ASCII));
            }
            answer.set(producer.send(message));
        });
        return answer.get();
    }

    private static Exception failure(Future<RecordMetadata> answer) {
        try {
            answer.get();
            return null;
        } catch (ExecutionException e) {
            return e.getCause() instanceof Exception cause ? cause : e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return e;
        }
    }
}
