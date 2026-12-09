package com.engineeringwithspringboot.kafka.batching;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.kafka.KafkaIntegrationTest;
import com.engineeringwithspringboot.kafka.Topics;
import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import com.engineeringwithspringboot.kafka.parcels.Status;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * Episode 6: import 5,000 scans. Asserts the producer's request count (its own metric) and the bytes the
 * brokers store per record (describeLogDirs), never the time it took.
 */
@KafkaIntegrationTest
public abstract class BatchingContractTest {

    static final int SCANS = 5_000;

    @Autowired Map<String, BulkImporter> strategies;
    @Autowired Topics topics;

    protected abstract String strategy();

    @Test
    void anImportCostsFewRequestsAndFewBytesPerScan() throws Exception {
        String topic = "ep6-" + strategy() + "-" + UUID.randomUUID();
        topics.create(topic, 3);
        var scans = IntStream.range(0, SCANS)
                .mapToObj(i -> ParcelScan.of("parcel-" + i, "shop-" + i % 50, Status.IN_TRANSIT))
                .toList();

        var report = strategies.get(strategy()).importAll(topic, scans);

        long stored = topics.endOffsets(topic).values().stream().mapToLong(Long::longValue).sum();
        long bytesPerScan = topics.storedBytes(topic) / Topics.REPLICATION_FACTOR / SCANS;
        System.out.printf("%s: %d requests, %d bytes stored per scan (per replica)%n", strategy(), report.requests(), bytesPerScan);

        assertThat(stored).as("scans stored (end offsets)").isEqualTo(SCANS);
        assertThat(report.requests()).as("requests to the brokers for %d scans (producer metric request-total)", SCANS)
                .isLessThanOrEqualTo(SCANS / 20);
        assertThat(bytesPerScan).as("bytes on disk per scan, per replica (describeLogDirs)").isLessThanOrEqualTo(100);
    }
}
