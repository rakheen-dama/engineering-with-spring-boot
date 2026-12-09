package com.engineeringwithspringboot.kafka.rebuild;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.kafka.KafkaIntegrationTest;
import com.engineeringwithspringboot.kafka.Topics;
import com.engineeringwithspringboot.kafka.parcels.Status;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Episode 9 (capstone): 300 parcels go through their whole journey, then new parcels keep arriving while
 * the broker cleans the topic up (retention or compaction, on a clock compressed to seconds). A view
 * rebuilt from the topic afterwards must know every parcel, with its latest status.
 */
@KafkaIntegrationTest
public abstract class RebuildContractTest {

    static final int PARCELS = 300;

    @Autowired Map<String, StatusLog> strategies;
    @Autowired TrackingViewRebuild rebuild;
    @Autowired Topics topics;
    @Autowired KafkaTemplate<String, String> kafka;

    protected abstract String strategy();

    @Test
    void aRebuiltViewKnowsEveryParcelAfterTheBrokerCleansUp() throws Exception {
        String topic = "ep9-" + strategy() + "-" + UUID.randomUUID();
        topics.create(topic, 1, strategies.get(strategy()).topicConfig());

        var expected = new HashMap<String, String>();
        long published = 0;
        for (var status : Status.values()) {
            for (int i = 0; i < PARCELS; i++) {
                kafka.send(topic, "parcel-" + i, status.name());
                expected.put("parcel-" + i, status.name());
                published++;
            }
        }
        kafka.flush();

        // Business goes on: a new parcel every 200 ms keeps closing segments, until the broker has removed
        // something (the topic holds fewer records than were published).
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        int fresh = 0;
        while (topics.readAll(topic).size() >= published && System.nanoTime() < deadline) {
            kafka.send(topic, "parcel-new-" + fresh, Status.PICKED_UP.name()).get();
            expected.put("parcel-new-" + fresh++, Status.PICKED_UP.name());
            published++;
            Thread.sleep(200);
        }
        long stored = topics.readAll(topic).size();
        System.out.printf("%s: %d records published, %d still stored, log start offset %s%n",
                strategy(), published, stored, topics.startOffsets(topic));
        assertThat(stored).as("records the broker still stores, of %d published", published).isLessThan(published);

        var view = rebuild.rebuild(topic);
        var missing = expected.keySet().stream().filter(p -> !view.containsKey(p)).count();
        var stale = expected.entrySet().stream()
                .filter(e -> view.containsKey(e.getKey()) && !view.get(e.getKey()).equals(e.getValue())).count();
        assertThat(missing).as("parcels the rebuilt view does not know, of %d", expected.size()).isZero();
        assertThat(stale).as("parcels rebuilt with an old status").isZero();
    }
}
