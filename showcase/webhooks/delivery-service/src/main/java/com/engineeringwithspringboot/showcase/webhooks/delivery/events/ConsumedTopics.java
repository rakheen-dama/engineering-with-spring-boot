package com.engineeringwithspringboot.showcase.webhooks.delivery.events;

import com.engineeringwithspringboot.showcase.webhooks.delivery.DeliveryProperties;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * The topics this service reads, declared here too, with the same settings as their producers (orders-service,
 * subscription-service). Whichever service starts first creates them, so the consumers never start on a topic that
 * doesn't exist yet. Off where topics are managed elsewhere (Strimzi {@code KafkaTopic}).
 */
@Configuration
@ConditionalOnBooleanProperty(name = "delivery.create-topics", matchIfMissing = true)
class ConsumedTopics {

    @Bean
    NewTopic orderEvents(DeliveryProperties properties, @Value("${delivery.topic-replicas:1}") short replicas) {
        return TopicBuilder.name(properties.topics().orders()).partitions(3).replicas(replicas).build();
    }

    @Bean
    NewTopic endpointSnapshots(DeliveryProperties properties, @Value("${delivery.topic-replicas:1}") short replicas) {
        return TopicBuilder.name(properties.topics().subscriptions()).partitions(3).replicas(replicas).compact()
                .build();
    }
}
