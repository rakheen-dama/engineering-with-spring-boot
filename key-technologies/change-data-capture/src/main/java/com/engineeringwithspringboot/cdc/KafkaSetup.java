package com.engineeringwithspringboot.cdc;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration(proxyBeanMethods = false)
class KafkaSetup {

    /**
     * The change topics exist before any listener subscribes; Debezium then writes into them.
     * One partition each: every change to a row is keyed by its primary key, so order per row would
     * survive more partitions too, but one keeps the demos easy to read.
     */
    @Bean
    KafkaAdmin.NewTopics changeTopics() {
        return new KafkaAdmin.NewTopics(
                topic("products"), topic("orders"), topic("outbox_events"), topic("profiles"), topic("reservations"), topic("cdc_markers"));
    }

    private static NewTopic topic(String table) {
        return TopicBuilder.name(ShopConnector.topic(table)).partitions(1).replicas(1).build();
    }

    /**
     * A change that fails is retried every 200 ms until it succeeds, never skipped: a skipped change is a copy
     * that silently differs from the source. (A change that can never succeed blocks its partition; that is the
     * price, and it is visible as consumer lag.)
     */
    @Bean
    CommonErrorHandler retryForever() {
        return new DefaultErrorHandler(new FixedBackOff(200, FixedBackOff.UNLIMITED_ATTEMPTS));
    }
}
