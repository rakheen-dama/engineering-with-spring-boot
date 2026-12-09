package com.engineeringwithspringboot.kafka.poison;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.kafka.Await;
import com.engineeringwithspringboot.kafka.KafkaIntegrationTest;
import com.engineeringwithspringboot.kafka.Topics;
import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import com.engineeringwithspringboot.kafka.parcels.Status;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Duration;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * Episode 7: 300 scans, one record that is not a scan at all, and five scans the gateway refuses twice.
 * Every real scan must be notified, the main topic must be fully consumed (zero lag), and the bad record
 * must be kept aside, not dropped.
 */
@KafkaIntegrationTest
public abstract class PoisonContractTest {

    static final int SCANS = 300;

    @Autowired Map<String, NotificationPipeline> strategies;
    @Autowired Notifier notifier;
    @Autowired Outages outages;
    @Autowired Topics topics;
    @Autowired KafkaTemplate<String, String> kafka;

    protected abstract String strategy();

    @Test
    void aPoisonRecordIsSetAsideAndEverythingElseIsNotified() throws Exception {
        var pipeline = strategies.get(strategy());
        long before = notifier.sent(pipeline.topic());
        var deadBefore = pipeline.deadLetterTopic().map(this::recordsIn).orElse(0L);

        var scans = IntStream.range(0, SCANS)
                .mapToObj(i -> ParcelScan.of("parcel-" + i, "shop-1", Status.OUT_FOR_DELIVERY))
                .toList();
        scans.stream().limit(5).forEach(s -> outages.failNext(s.eventId(), 2));   // the gateway hiccups
        for (int i = 0; i < SCANS; i++) {
            if (i == 20) kafka.send(pipeline.topic(), "parcel-x", "{\"parcelId\": \"parcel-x\", oops");   // the poison record
            kafka.send(pipeline.topic(), scans.get(i).parcelId(), scans.get(i).toJson());
        }
        kafka.flush();

        // Wait until everything is notified and consumed (retried scans come back from the retry topics
        // over a few seconds), or give up after 30 s.
        long lag = waitUntilDone(pipeline, before);
        long sent = notifier.sent(pipeline.topic()) - before;

        assertThat(sent).as("scans notified, of %d (consumer lag on %s: %d)", SCANS, pipeline.topic(), lag).isEqualTo(SCANS);
        assertThat(lag).as("records not yet consumed on %s (group %s)", pipeline.topic(), pipeline.groupId()).isZero();
        assertThat(pipeline.deadLetterTopic()).as("a place for records that can never be processed").isPresent();
        assertThat(recordsIn(pipeline.deadLetterTopic().get()) - deadBefore).as("records in the dead-letter topic").isEqualTo(1);
    }

    private long waitUntilDone(NotificationPipeline pipeline, long sentBefore) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        long lag = Long.MAX_VALUE;
        while (System.nanoTime() < deadline) {
            lag = Await.lag(topics, pipeline.groupId(), pipeline.topic());
            if (lag == 0 && notifier.sent(pipeline.topic()) - sentBefore == SCANS) break;
            Thread.sleep(250);
        }
        return lag;
    }

    private long recordsIn(String topic) {
        try {
            return topics.endOffsets(topic).values().stream().mapToLong(Long::longValue).sum();
        } catch (IllegalStateException notCreatedYet) {
            return 0;
        }
    }
}
