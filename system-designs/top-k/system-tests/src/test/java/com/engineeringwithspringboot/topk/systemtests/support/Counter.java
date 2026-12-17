package com.engineeringwithspringboot.topk.systemtests.support;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.common.TopicPartition;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import static org.awaitility.Awaitility.await;

/** counter-service's internal API, as an operator (or a contract) reads it. */
public final class Counter {

    private final SystemUnderTest system;

    public Counter(SystemUnderTest system) {
        this.system = system;
    }

    private RestClient http() {
        return RestClient.builder().baseUrl(system.uri(Service.COUNTER).toString()).requestFactory(Http.timeouts())
                .build();
    }

    public JsonNode stats() {
        return http().get().uri("/internal/stats").retrieve().body(JsonNode.class);
    }

    public long requestComputations() {
        return stats().get("computations").get("request").asLong();
    }

    public long rowsWritten() {
        return stats().get("rowsWritten").asLong();
    }

    /** What computing one window's top K reads on every shard (EXPLAIN ANALYZE). */
    public JsonNode explain(String window, int k) {
        return http().get().uri("/internal/explain?window={w}&k={k}", window, k).retrieve().body(JsonNode.class);
    }

    /**
     * Waits until counter-service has written every view on the topic so far: for each partition, the position it
     * reports as written reaches Kafka's end offset.
     */
    public void awaitApplied() {
        var ends = endOffsets();
        await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(100)).until(() -> {
            var applied = stats().get("applied");
            for (var end : ends.entrySet()) {
                var at = applied.get(String.valueOf(end.getKey()));
                if (end.getValue() > 0 && (at == null || at.asLong() < end.getValue())) {
                    return false;
                }
            }
            return true;
        });
    }

    private java.util.Map<Integer, Long> endOffsets() {
        var topic = system.viewsTopic();
        try (var admin = Infra.admin()) {
            var partitions = admin.describeTopics(List.of(topic)).allTopicNames().get().get(topic).partitions()
                    .stream().map(p -> new TopicPartition(topic, p.partition())).toList();
            var ends = admin.listOffsets(partitions.stream()
                    .collect(Collectors.toMap(p -> p, p -> OffsetSpec.latest()))).all().get();
            return ends.entrySet().stream()
                    .collect(Collectors.toMap(e -> e.getKey().partition(), e -> e.getValue().offset()));
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }
}
