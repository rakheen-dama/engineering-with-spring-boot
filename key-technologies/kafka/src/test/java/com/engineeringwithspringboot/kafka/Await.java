package com.engineeringwithspringboot.kafka;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;

import java.util.Map;
import java.util.stream.Collectors;

/** Waits on what Kafka reports, never on the clock. */
public final class Await {

    private Await() {
    }

    /** Committed offsets of the group, per partition of the topic (0 where nothing is committed). */
    public static Map<Integer, Long> committed(Admin admin, String group, String topic, Map<Integer, Long> partitions) {
        try {
            Map<org.apache.kafka.common.TopicPartition, OffsetAndMetadata> offsets =
                    admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get();
            return partitions.keySet().stream().collect(Collectors.toMap(p -> p, p -> {
                var o = offsets.get(new org.apache.kafka.common.TopicPartition(topic, p));
                return o == null ? 0L : o.offset();
            }));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Lag = end offset - committed offset, summed over the topic's partitions. */
    public static long lag(Topics topics, String group, String topic) {
        var ends = topics.endOffsets(topic);
        var committed = committed(topics.admin(), group, topic, ends);
        return ends.entrySet().stream().mapToLong(e -> e.getValue() - committed.get(e.getKey())).sum();
    }
}
