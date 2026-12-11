package com.engineeringwithspringboot.dynamodb.views;

import static com.engineeringwithspringboot.dynamodb.support.Keys.simpleTable;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;

@Configuration(proxyBeanMethods = false)
class ViewsSchema {

    static final String TABLE = "video-views";

    /** {@code shards}: how many partition keys one video's count is spread over (sharded-counter). */
    @ConfigurationProperties("ewsb.views")
    record ViewProperties(int shards) {
    }

    /** Partition key {@code pk}: the video id, or the video id plus a shard suffix. */
    @Bean
    CreateTableRequest videoViewsTable() {
        return simpleTable(TABLE, "pk");
    }
}
