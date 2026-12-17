package com.engineeringwithspringboot.topk.counter.publish;

import com.engineeringwithspringboot.topk.counter.CounterProperties;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * The topics this service touches. {@code views} is view-ingest's, declared here too with the same partitions:
 * whichever service starts first creates it. {@code topk.snapshots} is this service's: one key per window,
 * compacted, so the newest snapshot of every window stays readable and a new topk-service instance starts from it.
 */
@Configuration
class SnapshotTopics {

    @Bean
    NewTopic views(CounterProperties properties) {
        return TopicBuilder.name(properties.topics().views()).partitions(properties.partitions()).replicas(1).build();
    }

    @Bean
    NewTopic snapshots(CounterProperties properties) {
        return TopicBuilder.name(properties.topics().snapshots()).partitions(1).replicas(1)
                .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_COMPACT)
                .config(TopicConfig.MAX_MESSAGE_BYTES_CONFIG, String.valueOf(1024 * 1024))
                .build();
    }
}
