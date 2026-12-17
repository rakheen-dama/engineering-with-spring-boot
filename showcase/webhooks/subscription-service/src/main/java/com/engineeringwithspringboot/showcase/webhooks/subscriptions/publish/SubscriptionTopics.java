package com.engineeringwithspringboot.showcase.webhooks.subscriptions.publish;

import com.engineeringwithspringboot.showcase.webhooks.subscriptions.SubscriptionProperties;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Endpoint snapshots, keyed by endpoint id. Compacted: Kafka keeps at least the last snapshot sent for every endpoint
 * (the newest, because one relay sends them in order: {@link OutboxRelay}), so a new delivery-service database can
 * rebuild its whole copy by reading the topic from the start. Created here unless topics are managed elsewhere.
 */
@Configuration
class SubscriptionTopics {

    @Bean
    @ConditionalOnBooleanProperty(name = "subscriptions.create-topics", matchIfMissing = true)
    NewTopic endpointSnapshots(SubscriptionProperties properties) {
        return TopicBuilder.name(properties.topic()).partitions(3).replicas(properties.topicReplicas())
                .compact().build();
    }
}
