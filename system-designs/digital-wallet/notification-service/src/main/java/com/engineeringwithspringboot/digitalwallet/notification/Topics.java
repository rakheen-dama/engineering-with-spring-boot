package com.engineeringwithspringboot.digitalwallet.notification;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * {@code wallet.transactions}, declared here too (as wallet-service does, same partitions): whichever service starts
 * first creates it. Otherwise this service's consumer could create it on subscribing, with the broker's default of one
 * partition, and not see the partitions wallet-service adds until its metadata refresh, minutes later.
 */
@Configuration
class Topics {

    @Bean
    NewTopic transactionsTopic(@Value("${notification.topic}") String topic) {
        return TopicBuilder.name(topic).partitions(3).replicas(1).build();
    }
}
