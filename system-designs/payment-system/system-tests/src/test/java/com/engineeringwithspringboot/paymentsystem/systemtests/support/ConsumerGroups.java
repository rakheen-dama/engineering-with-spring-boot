package com.engineeringwithspringboot.paymentsystem.systemtests.support;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;

/** A consumer group's offsets, as an operator moves them with kafka-consumer-groups.sh --reset-offsets. */
public final class ConsumerGroups {

    private ConsumerGroups() {
    }

    /**
     * Rewinds a stopped group to the start of its topics: everything is delivered again once its consumers are back
     * (a replay after a bug fix, or what a crash before an offset commit does to the uncommitted part).
     */
    public static void rewind(String group, List<String> topics) throws Exception {
        try (var admin = admin()) {
            var offsets = new HashMap<TopicPartition, OffsetAndMetadata>();
            for (var partition : partitions(admin, topics)) {
                offsets.put(partition, new OffsetAndMetadata(0));
            }
            admin.alterConsumerGroupOffsets(group, offsets).all().get();
        }
    }

    /** Waits until the group has committed every topic's end offset: it has read all there is. */
    public static void awaitCaughtUp(String group, List<String> topics, Duration within) throws Exception {
        try (var admin = admin()) {
            var deadline = Instant.now().plus(within);
            while (true) {
                var partitions = partitions(admin, topics);
                var ends = admin.listOffsets(partitions.stream().collect(Collectors.toMap(p -> p, p -> OffsetSpec.latest())))
                        .all().get();
                var committed = admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get();
                boolean caughtUp = partitions.stream().allMatch(p -> {
                    var at = committed.get(p);
                    return ends.get(p).offset() == 0 || (at != null && at.offset() >= ends.get(p).offset());
                });
                if (caughtUp) {
                    return;
                }
                if (Instant.now().isAfter(deadline)) {
                    throw new AssertionError(group + " did not catch up with " + topics + " within " + within);
                }
                Thread.sleep(200);
            }
        }
    }

    private static Set<TopicPartition> partitions(Admin admin, List<String> topics) throws Exception {
        return admin.describeTopics(topics).allTopicNames().get().values().stream()
                .flatMap(d -> d.partitions().stream().map(p -> new TopicPartition(d.name(), p.partition())))
                .collect(Collectors.toSet());
    }

    private static Admin admin() {
        return Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, Infra.kafka()));
    }
}
