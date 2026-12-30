package com.engineeringwithspringboot.uber.matching.intake;

import com.engineeringwithspringboot.uber.matching.MatchingProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin.NewTopics;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.core.JacksonException;

@Configuration
class KafkaConfig {

    /** A request that can't be taken over now (Temporal is away) is tried until it can: skipped, a rider would wait for ever. */
    @Bean
    DefaultErrorHandler retryUntilApplied() {
        var handler = new DefaultErrorHandler(new FixedBackOff(1_000, FixedBackOff.UNLIMITED_ATTEMPTS));
        handler.addNotRetryableExceptions(JacksonException.class);
        return handler;
    }

    /** ride-service's topics, declared here too with the same settings: whoever starts first creates them. */
    @Bean
    NewTopics matchingTopics(MatchingProperties properties) {
        var topics = properties.topics();
        return new NewTopics(
                TopicBuilder.name(topics.requests()).partitions(topics.partitions()).replicas(1).build(),
                TopicBuilder.name(topics.updates()).partitions(topics.partitions()).replicas(1).build());
    }
}
