package com.engineeringwithspringboot.showcase.webhooks.delivery.events;

import com.engineeringwithspringboot.showcase.webhooks.delivery.DeliveryProperties;
import java.time.Duration;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * The topics this service reads, declared here too, with the same settings as their producers (orders-service,
 * subscription-service). Whichever service starts first creates them, so the consumers never start on a topic that
 * doesn't exist yet; and the dead-letter topics only this service writes. Off where topics are managed elsewhere
 * (Strimzi {@code KafkaTopic}).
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

    /** Where records that can never be processed go ({@link ListenerConfig}): kept 30 days, never compacted. */
    @Bean
    NewTopic orderEventsDeadLetters(DeliveryProperties properties,
                                    @Value("${delivery.topic-replicas:1}") short replicas) {
        return deadLetters(properties.topics().orders(), replicas);
    }

    @Bean
    NewTopic endpointSnapshotsDeadLetters(DeliveryProperties properties,
                                          @Value("${delivery.topic-replicas:1}") short replicas) {
        return deadLetters(properties.topics().subscriptions(), replicas);
    }

    private static NewTopic deadLetters(String topic, short replicas) {
        return TopicBuilder.name(ListenerConfig.deadLetters(topic)).partitions(3).replicas(replicas)
                .config("retention.ms", String.valueOf(Duration.ofDays(30).toMillis())).build();
    }
}
