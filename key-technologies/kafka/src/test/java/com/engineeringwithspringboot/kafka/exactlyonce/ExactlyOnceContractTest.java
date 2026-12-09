package com.engineeringwithspringboot.kafka.exactlyonce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.kafka.Await;
import com.engineeringwithspringboot.kafka.KafkaIntegrationTest;
import com.engineeringwithspringboot.kafka.Topics;
import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import com.engineeringwithspringboot.kafka.parcels.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Duration;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * Episode 10: the processor dies after writing a batch's confirmations and before committing its input
 * offsets, then restarts as the same instance. A downstream reader ({@code read_committed}) must see exactly
 * one confirmation per delivered scan.
 */
@KafkaIntegrationTest
public abstract class ExactlyOnceContractTest {

    static final int SCANS = 300;

    @Autowired Map<String, ConfirmationProcessor> strategies;
    @Autowired ProcessorCrashes crashes;
    @Autowired Topics topics;
    @Autowired KafkaTemplate<String, String> kafka;

    protected abstract String strategy();

    @AfterEach
    void disarm() {
        crashes.reset();
    }

    @Test
    void aCrashBetweenOutputAndOffsetCommitConfirmsEveryScanOnce() {
        String run = strategy() + "-" + UUID.randomUUID();
        String input = "ep10-scans-" + run, output = "ep10-confirmations-" + run, group = "ep10-" + run;
        topics.create(input, 3);
        topics.create(output, 3);
        var scans = IntStream.range(0, SCANS).mapToObj(i -> ParcelScan.of("parcel-" + i, "shop-1", Status.DELIVERED)).toList();
        scans.forEach(s -> kafka.send(input, s.parcelId(), s.toJson()));
        kafka.flush();

        var processor = strategies.get(strategy());
        crashes.crashBeforeCommitting(1);   // after the first batch is written, before it is committed
        var crashed = processor.start(input, output, group, "instance-1");
        try {
            await().atMost(Duration.ofSeconds(30)).until(crashed::crashed);
            // The same instance comes back (same instance id); the crashed one is never cleaned up.
            try (var restarted = processor.start(input, output, group, "instance-1")) {
                await().atMost(Duration.ofSeconds(60)).until(() -> Await.lag(topics, group, input) == 0);
                assertThat(restarted.crashed()).isFalse();
            }
        } finally {
            crashed.close();
        }

        var confirmed = topics.readAll(output).stream().map(r -> r.value()).toList();      // read_committed
        long inLog = topics.readAllUncommitted(output).size();
        System.out.printf("%s: %d confirmations visible to read_committed, %d records in the log (read_uncommitted)%n",
                strategy(), confirmed.size(), inLog);

        var expected = scans.stream().map(ParcelScan::eventId).collect(java.util.stream.Collectors.toSet());
        assertThat(expected.stream().filter(id -> !confirmed.contains(id)).count()).as("scans never confirmed").isZero();
        assertThat(confirmed.size() - new HashSet<>(confirmed).size())
                .as("scans confirmed twice, as a read_committed consumer of %s sees it", output).isZero();
    }
}
