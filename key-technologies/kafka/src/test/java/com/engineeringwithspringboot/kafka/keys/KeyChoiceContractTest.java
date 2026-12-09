package com.engineeringwithspringboot.kafka.keys;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.kafka.KafkaIntegrationTest;
import com.engineeringwithspringboot.kafka.Topics;
import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import com.engineeringwithspringboot.kafka.parcels.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * Episode 1. Asserts on what Kafka stored: which partition each record is in, in which offset order,
 * and how many records each partition holds (end offsets).
 */
@KafkaIntegrationTest
public abstract class KeyChoiceContractTest {

    static final int PARTITIONS = 6;

    @Autowired Map<String, ScanPublisher> strategies;
    @Autowired Topics topics;

    String topic;

    protected abstract String strategy();

    ScanPublisher publisher() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void freshTopic() {
        topic = "ep1-" + strategy() + "-" + UUID.randomUUID();
        topics.create(topic, PARTITIONS);
    }

    @Test
    void everyScanOfAParcelIsStoredOnOnePartitionInJourneyOrder() {
        // 300 parcels from 30 shops, scanned the way a depot does it: everything picked up, then in transit, ...
        var parcels = range(300);
        for (var status : Status.values()) {
            var sent = parcels.stream()
                    .map(p -> publisher().publish(topic, ParcelScan.of(p, "shop-" + (p.hashCode() & 0xff) % 30, status)))
                    .toArray(CompletableFuture[]::new);
            CompletableFuture.allOf(sent).join();
        }

        var journeys = new HashMap<String, List<String>>();   // parcel -> "partition:seq" in offset order
        for (var record : topics.readAll(topic)) {
            var scan = ParcelScan.fromJson(record.value());
            journeys.computeIfAbsent(scan.parcelId(), k -> new ArrayList<>()).add(record.partition() + ":" + scan.seq());
        }

        var split = journeys.entrySet().stream()
                .filter(e -> e.getValue().stream().map(s -> s.split(":")[0]).distinct().count() > 1)
                .map(e -> e.getKey() + "=" + e.getValue())
                .toList();
        assertThat(split).as("parcels whose scans Kafka stored on more than one partition (%d of %d), e.g. %s",
                split.size(), parcels.size(), split.stream().limit(3).toList()).isEmpty();

        journeys.forEach((parcel, stored) -> assertThat(stored.stream().map(s -> s.split(":")[1]).toList())
                .as("journey of %s in offset order", parcel)
                .containsExactly("1", "2", "3", "4"));
    }

    @Test
    void noPartitionHoldsMoreThanOneAndAHalfTimesItsShare() {
        // 2,000 parcels; one big shop sends 60% of them, 49 small shops the rest.
        var sent = range(2_000).stream()
                .map(p -> {
                    int n = Integer.parseInt(p.substring("parcel-".length()));
                    String merchant = n % 10 < 6 ? "megamart" : "shop-" + n % 49;
                    return publisher().publish(topic, ParcelScan.of(p, merchant, Status.PICKED_UP));
                })
                .toArray(CompletableFuture[]::new);
        CompletableFuture.allOf(sent).join();

        Map<Integer, Long> perPartition = topics.endOffsets(topic);
        long total = perPartition.values().stream().mapToLong(Long::longValue).sum();
        long busiest = Collections.max(perPartition.values());
        double fairShare = (double) total / PARTITIONS;
        assertThat(total).isEqualTo(2_000);
        assertThat(busiest)
                .as("busiest partition vs a fair share of %.0f; records per partition (end offsets): %s", fairShare, perPartition)
                .isLessThanOrEqualTo((long) (1.5 * fairShare));
    }

    static List<String> range(int n) {
        return java.util.stream.IntStream.range(0, n).mapToObj(i -> "parcel-" + i).collect(Collectors.toList());
    }
}
