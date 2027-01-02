package com.engineeringwithspringboot.showcase.instagram.feed;

import com.engineeringwithspringboot.showcase.instagram.feed.stores.Tables.Expiring;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

/** feed-service's tables (contracts/dynamodb.md). */
@Configuration(proxyBeanMethods = false)
public class Schema {

    public static final String ENTRIES = "feed-entries";
    public static final String READERS = "readers";
    public static final String FAN_OUTS = "fan-outs";

    /** A row per reader and post: who may see what, sorted by time. */
    @Bean
    CreateTableRequest entriesTable() {
        return CreateTableRequest.builder().tableName(ENTRIES).billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(attribute("user_id", ScalarAttributeType.S), attribute("post_id", ScalarAttributeType.S))
                .keySchema(key("user_id", KeyType.HASH), key("post_id", KeyType.RANGE)).build();
    }

    @Bean
    CreateTableRequest readersTable() {
        return CreateTableRequest.builder().tableName(READERS).billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(attribute("user_id", ScalarAttributeType.S)).keySchema(key("user_id", KeyType.HASH)).build();
    }

    /** A row per part of a post's fan-out. */
    @Bean
    CreateTableRequest fanOutsTable() {
        return CreateTableRequest.builder().tableName(FAN_OUTS).billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(attribute("post_id", ScalarAttributeType.S), attribute("part", ScalarAttributeType.N))
                .keySchema(key("post_id", KeyType.HASH), key("part", KeyType.RANGE)).build();
    }

    /** When a row's time is up. It only tidies up: nobody relies on a row being gone. */
    @Bean
    Expiring entriesExpire() {
        return new Expiring(ENTRIES, "expires_at");
    }

    @Bean
    Expiring fanOutsExpire() {
        return new Expiring(FAN_OUTS, "expires_at");
    }

    private static AttributeDefinition attribute(String name, ScalarAttributeType type) {
        return AttributeDefinition.builder().attributeName(name).attributeType(type).build();
    }

    private static KeySchemaElement key(String name, KeyType type) {
        return KeySchemaElement.builder().attributeName(name).keyType(type).build();
    }
}
