package com.engineeringwithspringboot.scalingwrites.kafka;

import com.engineeringwithspringboot.scalingwrites.ScalingWritesProperties;
import java.time.Duration;
import java.util.List;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration(proxyBeanMethods = false)
class KafkaConfig {

    @Bean
    KafkaAdmin.NewTopics topics(ScalingWritesProperties props) {
        return new KafkaAdmin.NewTopics(all(props).toArray(NewTopic[]::new));
    }

    @Bean
    TopicsReady topicsReady(Admin admin, ScalingWritesProperties props) {
        return new TopicsReady(admin, all(props), Duration.ofSeconds(30));
    }

    private static List<NewTopic> all(ScalingWritesProperties props) {
        int partitions = props.partitions();
        return List.of(
                topic(Topics.QUEUED, partitions),
                topic(Topics.BATCH_LOG, partitions),
                topic(Topics.SHED, partitions),
                topic(Topics.HOT_SPLIT, partitions),
                topic(Topics.LIVE_LIKES, partitions),
                topic(Topics.LIVE_ROOT_FLAT, 1),
                topic(Topics.LIVE_ROOT_HIERARCHICAL, 1),
                topic(Topics.LIVE_SNAPSHOTS, 1),
                topic(Topics.LIVE_LIKES_EXACTLY_ONCE, partitions),
                topic(Topics.LIVE_ROOT_EXACTLY_ONCE, 1));
    }

    /**
     * A write we acknowledged must never be skipped. Spring Kafka's default gives up on a record
     * after ten attempts and moves on; here a failing record (or batch) is retried until it works.
     */
    @Bean
    CommonErrorHandler retryForever() {
        return new DefaultErrorHandler(new FixedBackOff(100, FixedBackOff.UNLIMITED_ATTEMPTS));
    }

    /** Reads partition end offsets for the lag monitor (episode 5). */
    @Bean(destroyMethod = "close")
    Admin kafkaAdminClient(KafkaAdmin kafkaAdmin) {
        return Admin.create(kafkaAdmin.getConfigurationProperties());
    }

    private static NewTopic topic(String name, int partitions) {
        return TopicBuilder.name(name).partitions(partitions).replicas(1).build();
    }
}
