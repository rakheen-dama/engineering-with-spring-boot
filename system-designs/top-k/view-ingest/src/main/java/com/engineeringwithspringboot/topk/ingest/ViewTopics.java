package com.engineeringwithspringboot.topk.ingest;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * The topic this service writes. counter-service declares it too, with the same partitions: whichever starts first
 * creates it (the broker doesn't create topics on its own).
 */
@Configuration
class ViewTopics {

    @Bean
    NewTopic views(IngestProperties properties) {
        return TopicBuilder.name(properties.topic()).partitions(properties.partitions()).replicas(1).build();
    }
}
