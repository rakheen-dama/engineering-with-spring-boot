package com.engineeringwithspringboot.showcase.webhooks.orders.publish;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * The topic this service owns. Keyed by order id, so one order's events stay in one partition, in order.
 * Created here unless topics are managed elsewhere ({@code orders.create-topics=false}: Strimzi on Kubernetes).
 */
@Configuration
public class OrderTopics {

    private final String events;

    OrderTopics(@Value("${orders.topic}") String events) {
        this.events = events;
    }

    public String events() {
        return events;
    }

    @Bean
    @ConditionalOnBooleanProperty(name = "orders.create-topics", matchIfMissing = true)
    NewTopic orderEvents(@Value("${orders.topic-replicas:1}") short replicas) {
        return TopicBuilder.name(events).partitions(3).replicas(replicas).build();
    }
}
