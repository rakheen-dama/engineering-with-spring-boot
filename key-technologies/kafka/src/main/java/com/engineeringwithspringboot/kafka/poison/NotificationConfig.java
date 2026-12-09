package com.engineeringwithspringboot.kafka.poison;

import com.engineeringwithspringboot.kafka.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration(proxyBeanMethods = false)
class NotificationConfig {

    @Bean
    KafkaAdmin.NewTopics notificationTopics() {
        return new KafkaAdmin.NewTopics(topic(RetryInPlace.TOPIC), topic(RetryTopics.TOPIC));
    }

    /** {@code retry-in-place}: never give up on a record, never skip one. */
    @Bean
    ConcurrentKafkaListenerContainerFactory<Object, Object> retryInPlaceFactory(ConsumerFactory<Object, Object> consumers) {
        var factory = new ConcurrentKafkaListenerContainerFactory<Object, Object>();
        factory.setConsumerFactory(consumers);
        factory.setCommonErrorHandler(new DefaultErrorHandler(new FixedBackOff(500, FixedBackOff.UNLIMITED_ATTEMPTS)));
        return factory;
    }

    private static NewTopic topic(String name) {
        return TopicBuilder.name(name).partitions(3).replicas(Topics.REPLICATION_FACTOR)
                .config("min.insync.replicas", Topics.MIN_IN_SYNC).build();
    }
}
