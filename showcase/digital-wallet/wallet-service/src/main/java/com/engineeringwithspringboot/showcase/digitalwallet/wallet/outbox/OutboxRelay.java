package com.engineeringwithspringboot.showcase.digitalwallet.wallet.outbox;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.WalletProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.PollLog;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.TraceContexts;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.KafkaException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends the outbox to Kafka in the order it was written: at least once, and one relay at a time across instances, so each
 * person's events stay in order. A batch is one transaction: sent without waiting in between, then marked up to the
 * first that failed. The rest go again, from that one on.
 * <p>
 * Kafka is asked for the topic before the transaction begins. While it is away each run ends there, after
 * {@code max.block.ms}, with no connection taken and no transaction open.
 */
@Component
class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    record Row(long id, String messageKey, String payload, String traceparent) {
    }

    /** @param failure of the first row that Kafka didn't take; null when it has them all */
    private record Batch(int size, Exception failure) {
    }

    private final JdbcClient db;
    private final TransactionTemplate transaction;
    private final KafkaTemplate<String, String> kafka;
    private final MovementsTopic topic;
    private final TraceContexts traces;
    private final int batchSize;
    private final PollLog database = new PollLog(log, "outbox relay");
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile boolean kafkaAway;

    OutboxRelay(JdbcClient db, PlatformTransactionManager transactions, KafkaTemplate<String, String> kafka,
                MovementsTopic topic, TraceContexts traces, WalletProperties properties) {
        this.db = db;
        this.transaction = new TransactionTemplate(transactions);
        this.kafka = kafka;
        this.topic = topic;
        this.traces = traces;
        this.batchSize = properties.relay().batch();
    }

    /** At a fixed rate, each on a thread of its own: a run that comes while the last one is still at work has nothing to do. */
    @Scheduled(fixedRateString = "${wallet.relay.interval}")
    void run() {
        if (running.compareAndSet(false, true)) {
            try {
                database.poll(this::sendWaiting);
            } finally {
                running.set(false);
            }
        }
    }

    private void sendWaiting() {
        var failure = askForTopic();
        if (failure == null) {
            Batch batch;
            do {
                batch = transaction.execute(status -> sendBatch());
            } while (batch.failure() == null && batch.size() == batchSize);
            failure = batch.failure();
            if (failure != null) {
                kafka.getProducerFactory().reset();       // the next one has to find Kafka before it can send
            }
        }
        report(failure);
    }

    /** Answered from memory while the producer knows the topic. */
    private Exception askForTopic() {
        try {
            topic.declare();
            kafka.partitionsFor(topic.name());
            return null;
        } catch (RuntimeException e) {
            return e;
        }
    }

    private Batch sendBatch() {
        if (!db.sql("SELECT pg_try_advisory_xact_lock(hashtext('wallet-outbox-relay'))").query(Boolean.class).single()) {
            return new Batch(0, null);                    // another instance is at it
        }
        var rows = db.sql("""
                SELECT id, message_key, payload, traceparent FROM outbox
                WHERE sent_at IS NULL ORDER BY id LIMIT :batch""")
                .param("batch", batchSize).query(Row.class).list();
        if (rows.isEmpty()) {
            return new Batch(0, null);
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
            db.sql("UPDATE outbox SET sent_at = now() WHERE id = ANY(:sent::bigint[])")
                    .param("sent", sent.toArray(Long[]::new)).update();
        }
        return new Batch(rows.size(), failure);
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
        var message = new ProducerRecord<>(topic.name(), row.messageKey(), row.payload());
        if (row.traceparent() == null) {
            return producer.send(message);
        }
        var answer = new AtomicReference<Future<RecordMetadata>>();
        traces.continueTrace(row.traceparent(), "send " + topic.name(), () -> {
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

    /** One line when Kafka goes and one when it is back. */
    private void report(Exception failure) {
        if (failure != null && !kafkaAway) {
            log.warn("outbox relay: Kafka doesn't take events; they wait in the outbox, trying on quietly ({}: {})",
                    failure.getClass().getSimpleName(), failure.getMessage());
        } else if (failure == null && kafkaAway) {
            log.info("outbox relay: Kafka is back");
        }
        kafkaAway = failure != null;
    }
}
