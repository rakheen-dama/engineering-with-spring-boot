package com.engineeringwithspringboot.newsfeed.feed.store;

import com.engineeringwithspringboot.newsfeed.feed.FeedProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

@Configuration
class StoreConfig {

    @Bean
    FeedStore feedStore(FeedProperties properties, DynamoDbClient dynamoDb) {
        return switch (properties.layout()) {
            case LIST -> new ListStore(dynamoDb, properties.length());
            case ENTRIES -> new EntriesStore(dynamoDb, properties.retention());
        };
    }
}
