package com.engineeringwithspringboot.webhooks.orders.publish;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/** The topic this service owns. Keyed by order id, so one order's events stay in one partition, in order. */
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
    NewTopic orderEvents() {
        return TopicBuilder.name(events).partitions(3).replicas(1).build();
    }
}
