package com.engineeringwithspringboot.newsfeed.feed;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

/** feed-service's tables. */
@Configuration
public class Schema {

    /** One item per reader and post. */
    public static final String ENTRIES = "feed-entries";
    /** Episode 5's ❌ option: one item per reader. */
    public static final String LISTS = "feed-lists";
    /** When somebody last read their feed, and how far back it is complete. */
    public static final String READERS = "readers";

    @Bean
    CreateTableRequest feedEntriesTable() {
        return table(ENTRIES).attributeDefinitions(string("user_id"), string("post_id"))
                .keySchema(key("user_id", KeyType.HASH), key("post_id", KeyType.RANGE)).build();
    }

    @Bean
    CreateTableRequest feedListsTable() {
        return table(LISTS).attributeDefinitions(string("user_id")).keySchema(key("user_id", KeyType.HASH)).build();
    }

    @Bean
    CreateTableRequest readersTable() {
        return table(READERS).attributeDefinitions(string("user_id")).keySchema(key("user_id", KeyType.HASH)).build();
    }

    private static CreateTableRequest.Builder table(String name) {
        return CreateTableRequest.builder().tableName(name).billingMode(BillingMode.PAY_PER_REQUEST);
    }

    private static AttributeDefinition string(String name) {
        return AttributeDefinition.builder().attributeName(name).attributeType(ScalarAttributeType.S).build();
    }

    private static KeySchemaElement key(String name, KeyType type) {
        return KeySchemaElement.builder().attributeName(name).keyType(type).build();
    }
}
