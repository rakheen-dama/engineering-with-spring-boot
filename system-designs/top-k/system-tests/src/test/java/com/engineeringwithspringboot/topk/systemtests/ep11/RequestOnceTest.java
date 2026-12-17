package com.engineeringwithspringboot.topk.systemtests.ep11;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.topk.systemtests.support.Infra;
import com.engineeringwithspringboot.topk.systemtests.support.Service;
import com.engineeringwithspringboot.topk.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.topk.systemtests.support.View;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;

/**
 * A request is one Kafka transaction carrying its {@code Idempotency-Key}: all of its views are recorded or none.
 * Each shard counts a key's first copy and skips the others, keeping one row per request it counted.
 */
class RequestOnceTest extends ResendContract {

    @Override
    String requests() {
        return "transactional";
    }

    @Override
    String dedupe() {
        return "request-key";
    }

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        // The system tests turn tracing off, and with it trace propagation. On here, for view-ingest, with nothing
        // sampled: contexts still propagate (traceparent), but no span is exported (there is no Jaeger here).
        system.set(Service.INGEST, "management.tracing.export.enabled", "true")
                .set(Service.INGEST, "management.tracing.sampling.probability", "0.0");
    }

    /**
     * The transactional sends use a KafkaTemplate of their own, not Boot's bean, so it is given the application's
     * observation registry: without it, its records carry no trace and a view's trace ends at view-ingest.
     */
    @Test
    void eachRecordCarriesTheRequestsTrace() {
        var at = clock.instant().minus(Duration.ofMinutes(5));
        var views = List.of(new View("t-traced", "u1", at), new View("t-traced", "u2", at),
                new View("t-traced", "u3", at));
        assertThat(api.send(views, UUID.randomUUID().toString())).isEqualTo(202);
        truth.add(views);   // counted too: the contract's other test may run after this one

        var records = new ArrayList<ConsumerRecord<String, String>>();
        try (var consumer = new KafkaConsumer<String, String>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, Infra.kafka(),
                ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_committed",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class))) {
            var partitions = consumer.partitionsFor(system.viewsTopic()).stream()
                    .map(p -> new TopicPartition(p.topic(), p.partition())).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            await().atMost(Duration.ofSeconds(30)).until(() -> {
                for (var r : consumer.poll(Duration.ofMillis(200))) {
                    if (r.value().contains("\"t-traced\"")) {
                        records.add(r);
                    }
                }
                return records.size() == views.size();
            });
        }
        assertThat(records).allSatisfy(r -> assertThat(r.headers().lastHeader("traceparent"))
                .as("traceparent on %s", r.value()).isNotNull());
    }
}
