package com.engineeringwithspringboot.kafka.keys;

import com.engineeringwithspringboot.kafka.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * The topic the HTTP API writes scans to: six partitions, three replicas. Declared as a bean so Spring's
 * KafkaAdmin creates it before any listener starts. (Brokers here do not auto-create topics: a consumer
 * subscribing first would otherwise get a one-partition, one-replica topic.)
 */
@Configuration(proxyBeanMethods = false)
class ScanTopic {

    static final String NAME = "parcel-scans";
    static final int PARTITIONS = 6;

    @Bean
    NewTopic parcelScans() {
        return TopicBuilder.name(NAME).partitions(PARTITIONS).replicas(Topics.REPLICATION_FACTOR)
                .config("min.insync.replicas", Topics.MIN_IN_SYNC)
                .build();
    }
}
