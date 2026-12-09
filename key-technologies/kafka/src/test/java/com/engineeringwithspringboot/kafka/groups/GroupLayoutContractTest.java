package com.engineeringwithspringboot.kafka.groups;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.kafka.Await;
import com.engineeringwithspringboot.kafka.KafkaIntegrationTest;
import com.engineeringwithspringboot.kafka.Topics;
import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import com.engineeringwithspringboot.kafka.parcels.Status;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

/** Episode 2: two services read the same topic. Each must see every scan. */
@KafkaIntegrationTest
public abstract class GroupLayoutContractTest {

    static final List<String> SERVICES = List.of("notifications", "analytics");
    static final int SCANS = 600;

    @Autowired Map<String, GroupLayout> strategies;
    @Autowired ServiceInbox inbox;
    @Autowired Topics topics;
    @Autowired KafkaTemplate<String, String> kafka;

    protected abstract String strategy();

    @Test
    void everyServiceReceivesEveryScan() throws Exception {
        var layout = strategies.get(strategy());
        String topic = "ep2-" + strategy() + "-" + UUID.randomUUID();
        topics.create(topic, 3);

        var loops = SERVICES.stream().map(s -> inbox.subscribe(s, topic, layout)).toList();
        try {
            IntStream.range(0, SCANS).forEach(i -> kafka.send(topic, "parcel-" + i,
                    ParcelScan.of("parcel-" + i, "shop-1", Status.PICKED_UP).toJson()));
            kafka.flush();

            // Done when every group in play has committed up to the end of the topic: zero lag.
            var groups = SERVICES.stream().map(layout::groupId).distinct().toList();
            await().atMost(Duration.ofSeconds(60)).until(() ->
                    groups.stream().allMatch(g -> Await.lag(topics, g, topic) == 0));
        } finally {
            for (var loop : loops) loop.close();
        }

        for (var service : SERVICES) {
            assertThat(inbox.received(service, topic))
                    .as("scans %s received (group %s), of %d", service, layout.groupId(service), SCANS)
                    .isEqualTo(SCANS);
        }
    }
}
