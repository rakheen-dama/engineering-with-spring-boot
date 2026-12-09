package com.engineeringwithspringboot.kafka.commits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.kafka.Await;
import com.engineeringwithspringboot.kafka.ConsumerLoop;
import com.engineeringwithspringboot.kafka.KafkaIntegrationTest;
import com.engineeringwithspringboot.kafka.Topics;
import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import com.engineeringwithspringboot.kafka.parcels.Status;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * Episode 3: the consumer dies in the middle of a batch and restarts. Afterwards every scan must have been
 * applied exactly once, and the group's committed offsets must be at the end of the topic.
 */
@KafkaIntegrationTest
public abstract class CommitTimingContractTest {

    static final int SCANS = 600;

    @Autowired Map<String, ScanApplier> strategies;
    @Autowired AppliedScans applied;
    @Autowired Crashes crashes;
    @Autowired Topics topics;
    @Autowired KafkaTemplate<String, String> kafka;
    @Value("${spring.kafka.bootstrap-servers}") String bootstrapServers;

    protected abstract String strategy();

    @AfterEach
    void disarm() {
        crashes.reset();
    }

    @Test
    void aCrashMidBatchNeitherLosesNorRepeatsAScan() throws Exception {
        String topic = "ep3-" + strategy() + "-" + UUID.randomUUID();
        String group = "ep3-" + UUID.randomUUID();
        topics.create(topic, 3);
        IntStream.range(0, SCANS).forEach(i -> kafka.send(topic, "parcel-" + i,
                ParcelScan.of("parcel-" + i, "shop-1", Status.IN_TRANSIT).toJson()));
        kafka.flush();

        var handler = strategies.get(strategy());
        var settings = Map.<String, Object>of(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 50);

        crashes.crashBeforeApplying(275);   // the middle of the sixth batch of 50
        var first = ConsumerLoop.start(bootstrapServers, group, List.of(topic), settings, handler::handle);
        await().atMost(Duration.ofSeconds(30)).until(first::crashed);

        try (var restarted = ConsumerLoop.start(bootstrapServers, group, List.of(topic), settings, handler::handle)) {
            await().atMost(Duration.ofSeconds(60)).until(() -> Await.lag(topics, group, topic) == 0);
            assertThat(restarted.crashed()).isFalse();
        }

        long distinct = applied.distinctScans(topic);
        long applications = applied.applications(topic);
        assertThat(SCANS - distinct).as("scans never applied (lost), of %d", SCANS).isZero();
        assertThat(applications - distinct).as("extra applications (scans applied twice)").isZero();
    }
}
