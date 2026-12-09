package com.engineeringwithspringboot.kafka.queues;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.kafka.KafkaIntegrationTest;
import com.engineeringwithspringboot.kafka.Topics;
import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import com.engineeringwithspringboot.kafka.parcels.Status;
import org.apache.kafka.clients.admin.MemberDescription;
import org.apache.kafka.clients.admin.ShareMemberDescription;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * Episode 8: 120 labels and one record that is not a scan, on a 3-partition topic, for 6 workers.
 * Every worker must get work (and Kafka must have given every member a partition), every label must be
 * printed, and the bad record must end up in a dead-letter topic.
 */
@KafkaIntegrationTest
public abstract class QueueContractTest {

    static final int LABELS = 120;
    static final int WORKERS = 6;

    @Autowired Map<String, LabelWorkers> strategies;
    @Autowired Topics topics;
    @Autowired KafkaTemplate<String, String> kafka;

    protected abstract String strategy();

    @Test
    void sixWorkersShareThreePartitionsAndAPoisonRecordIsKeptAside() throws Exception {
        String topic = "ep8-" + strategy() + "-" + UUID.randomUUID();
        String group = "labels-" + UUID.randomUUID().toString().substring(0, 8);
        topics.create(topic, 3);
        IntStream.range(0, LABELS).forEach(i -> {
            if (i == 10) kafka.send(topic, "parcel-jam", "not a scan");
            kafka.send(topic, "parcel-" + i, ParcelScan.of("parcel-" + i, "shop-1", Status.OUT_FOR_DELIVERY).toJson());
        });
        kafka.flush();

        try (var crew = strategies.get(strategy()).start(topic, group, WORKERS)) {
            long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
            while (crew.printer().labelsPrinted() < LABELS && System.nanoTime() < deadline) Thread.sleep(100);
            var withoutPartitions = membersWithoutPartitions(group);
            var perWorker = crew.printer().printedPerWorker();
            long idle = perWorker.values().stream().filter(n -> n == 0).count();
            System.out.printf("%s: labels per worker %s%n", strategy(), perWorker);

            assertThat(idle).as("workers that printed nothing; labels per worker: %s", perWorker).isZero();
            assertThat(withoutPartitions).as("group members Kafka assigned no partition to").isZero();
            assertThat(crew.printer().labelsPrinted()).as("labels printed").isEqualTo(LABELS);
            assertThat(crew.deadLetterTopic()).as("a place for records that can never be printed").isPresent();
            String dlq = crew.deadLetterTopic().get();
            while (totalRecords(dlq) == 0 && System.nanoTime() < deadline) Thread.sleep(100);
            assertThat(totalRecords(dlq)).as("records in %s", dlq).isEqualTo(1);
        }
    }

    private long membersWithoutPartitions(String group) throws Exception {
        var admin = topics.admin();
        if (strategy().equals("share-group")) {
            var members = admin.describeShareGroups(List.of(group)).all().get().get(group).members();
            return members.stream().map(ShareMemberDescription::assignment).filter(a -> a.topicPartitions().isEmpty()).count();
        }
        var members = admin.describeConsumerGroups(List.of(group)).all().get().get(group).members();
        return members.stream().map(MemberDescription::assignment).filter(a -> a.topicPartitions().isEmpty()).count();
    }

    private long totalRecords(String topic) {
        return topics.endOffsets(topic).values().stream().mapToLong(Long::longValue).sum();
    }
}
