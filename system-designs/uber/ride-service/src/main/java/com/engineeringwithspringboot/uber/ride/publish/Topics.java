package com.engineeringwithspringboot.uber.ride.publish;

import com.engineeringwithspringboot.uber.ride.RideProperties;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin.NewTopics;

/** This service's topics. Their consumers declare them too: whichever service starts first creates them. */
@Configuration
class Topics {

    @Bean
    NewTopics rideTopics(RideProperties properties) {
        var topics = properties.topics();
        return new NewTopics(topic(topics.requests(), topics), topic(topics.updates(), topics),
                topic(topics.drivers(), topics));
    }

    private static NewTopic topic(String name, RideProperties.Topics topics) {
        return TopicBuilder.name(name).partitions(topics.partitions()).replicas(1).build();
    }
}
