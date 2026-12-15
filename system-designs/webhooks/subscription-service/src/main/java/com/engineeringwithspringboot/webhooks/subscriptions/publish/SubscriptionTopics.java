package com.engineeringwithspringboot.webhooks.subscriptions.publish;

import com.engineeringwithspringboot.webhooks.subscriptions.SubscriptionProperties;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Endpoint snapshots, keyed by endpoint id. Compacted: Kafka keeps at least the latest snapshot of every endpoint,
 * so a new delivery-service database can rebuild its whole copy by reading the topic from the start.
 */
@Configuration
class SubscriptionTopics {

    @Bean
    NewTopic endpointSnapshots(SubscriptionProperties properties) {
        return TopicBuilder.name(properties.topic()).partitions(3).replicas(1).compact().build();
    }
}
