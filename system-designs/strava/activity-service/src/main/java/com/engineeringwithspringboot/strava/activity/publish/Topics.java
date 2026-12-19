package com.engineeringwithspringboot.strava.activity.publish;

import com.engineeringwithspringboot.strava.activity.ActivityProperties;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/** This service's topics. Their consumers declare them too: whichever service starts first creates them. */
@Configuration
class Topics {

    @Bean
    NewTopic activitiesTopic(ActivityProperties properties) {
        var topics = properties.topics();
        return TopicBuilder.name(topics.activities()).partitions(topics.partitions()).replicas(1).build();
    }

    /** Compacted: the newest state of every friendship stays, so live-service can always read them all. */
    @Bean
    NewTopic friendshipsTopic(ActivityProperties properties) {
        return TopicBuilder.name(properties.topics().friendships()).partitions(1).replicas(1)
                .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_COMPACT).build();
    }
}
