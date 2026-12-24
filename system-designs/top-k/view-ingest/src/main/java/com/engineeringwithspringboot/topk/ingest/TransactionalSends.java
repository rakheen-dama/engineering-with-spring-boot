package com.engineeringwithspringboot.topk.ingest;

import io.micrometer.observation.ObservationRegistry;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Episode 11: a request is one Kafka transaction, so its views are recorded all together or not at all (consumers
 * read {@code read_committed}): after a 503 it was recorded whole or not at all (not at all when a send failed; whole
 * is possible when a commit timed out with its outcome unknown). Each record carries the request's
 * {@code Idempotency-Key} and an id of this attempt, so counter-service can count a key's first copy and skip the
 * copies a player sends when a 202 was lost.
 *
 * <p>Its own producer factory, not a bean: a second KafkaTemplate bean would turn Boot's own one off.
 */
final class TransactionalSends implements ViewSender, DisposableBean {

    static final String REQUEST_KEY = "request-key";
    static final String COPY = "copy";

    private final DefaultKafkaProducerFactory<String, String> producers;
    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final IngestProperties properties;
    private final List<SendHooks> hooks;

    TransactionalSends(java.util.Map<String, Object> producerProperties, JsonMapper json,
                       IngestProperties properties, List<SendHooks> hooks, ObservationRegistry observations) {
        this.producers = new DefaultKafkaProducerFactory<>(producerProperties, new StringSerializer(),
                new StringSerializer());
        this.producers.setTransactionIdPrefix(properties.transactionIdPrefix());
        // A new producer whose initTransactions() fails (within max.block.ms) is closed with this timeout, inside the
        // request: 1 s, not the default 30 s, so a cold start that fails still answers within the request's bound.
        this.producers.setPhysicalCloseTimeout(1);   // seconds
        this.kafka = new KafkaTemplate<>(producers);
        // Not a bean, so Spring doesn't hand it the registry: without it, records would carry no trace.
        this.kafka.setObservationRegistry(observations);
        this.kafka.setObservationEnabled(true);
        // And after a failed begin, commit or abort, the template closes the producer: 1 s, not its default 5 s.
        this.kafka.setCloseTimeout(java.time.Duration.ofSeconds(1));
        this.json = json;
        this.properties = properties;
        this.hooks = hooks;
    }

    @Override
    public void send(List<ViewEvent> views, String requestKey) {
        var deadline = new Deadline(properties.sendTimeout());
        var copy = UUID.randomUUID().toString();
        // A throw inside the callback aborts the transaction: none of the request's views is ever read.
        kafka.executeInTransaction(ops -> {
            var sends = new ArrayList<CompletableFuture<?>>(views.size());
            for (int i = 0; i < views.size(); i++) {
                deadline.check();
                var view = views.get(i);
                var headers = new RecordHeaders();
                headers.add(REQUEST_KEY, requestKey.getBytes(StandardCharsets.UTF_8));
                headers.add(COPY, copy.getBytes(StandardCharsets.UTF_8));
                sends.add(ops.send(new ProducerRecord<>(properties.topic(), null, properties.key().of(view),
                        json.writeValueAsString(view), headers)));
                int index = i;
                hooks.forEach(h -> h.afterSend(index));
            }
            deadline.await(sends);
            return null;
        });
    }

    /** An empty transaction: the producer registers its id, fetches the metadata, and is kept for the next request. */
    @Override
    public void warmUp() {
        kafka.executeInTransaction(ops -> ops.partitionsFor(properties.topic()));
    }

    @Override
    public void destroy() {
        producers.destroy();
    }
}
