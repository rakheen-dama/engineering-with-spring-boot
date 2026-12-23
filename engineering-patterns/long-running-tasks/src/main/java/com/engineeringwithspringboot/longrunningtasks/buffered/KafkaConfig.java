package com.engineeringwithspringboot.longrunningtasks.buffered;

import com.engineeringwithspringboot.longrunningtasks.LongTasksProperties;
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
    NewTopic exportJobsTopic(LongTasksProperties properties) {
        var buffered = properties.buffered();
        return TopicBuilder.name(buffered.topic()).partitions(buffered.partitions()).replicas(1).build();
    }

    @Bean(destroyMethod = "close")
    Admin kafkaAdminClient(KafkaAdmin kafkaAdmin) {
        return Admin.create(kafkaAdmin.getConfigurationProperties());
    }

    @Bean
    TopicsReady topicsReady(Admin admin, NewTopic exportJobsTopic) {
        return new TopicsReady(admin, List.of(exportJobsTopic), Duration.ofSeconds(30));
    }

    /**
     * An accepted job must never be skipped. Spring Kafka's default gives up on a record after
     * ten attempts and moves on; here the relay retries a record until Redis takes it.
     */
    @Bean
    CommonErrorHandler retryForever() {
        return new DefaultErrorHandler(new FixedBackOff(200, FixedBackOff.UNLIMITED_ATTEMPTS));
    }
}
