package com.engineeringwithspringboot.showcase.instagram.follow;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.GlobalSecondaryIndex;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ProjectionType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;
import software.amazon.awssdk.services.dynamodb.model.StreamViewType;

/** follow-service's tables (contracts/dynamodb.md). */
@Configuration(proxyBeanMethods = false)
public class Schema {

    public static final String FOLLOWS = "follows";
    public static final String BY_FOLLOWEE = "by-followee";
    public static final String ACCOUNTS = "accounts";
    public static final String CELEBRITIES = "celebrities";
    public static final String LISTED = "listed";

    /** A row per follow: "whom do they follow?" by its key, "who follows them?" by the index. */
    @Bean
    CreateTableRequest followsTable() {
        return CreateTableRequest.builder().tableName(FOLLOWS).billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(string("follower_id"), string("followee_id"))
                .keySchema(key("follower_id", KeyType.HASH), key("followee_id", KeyType.RANGE))
                .globalSecondaryIndexes(index(BY_FOLLOWEE, "followee_id", "follower_id", ProjectionType.KEYS_ONLY))
                .streamSpecification(s -> s.streamEnabled(true).streamViewType(StreamViewType.NEW_IMAGE))
                .build();
    }

    /** Both indexes are sparse: only accounts that have the attribute are in them. */
    @Bean
    CreateTableRequest accountsTable() {
        return CreateTableRequest.builder().tableName(ACCOUNTS).billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(string("user_id"), string("celebrity"), string("listed"))
                .keySchema(key("user_id", KeyType.HASH))
                .globalSecondaryIndexes(index(CELEBRITIES, "celebrity", "user_id", ProjectionType.KEYS_ONLY),
                        index(LISTED, "listed", "user_id", ProjectionType.ALL))
                .build();
    }

    private static GlobalSecondaryIndex index(String name, String hash, String range, ProjectionType attributes) {
        return GlobalSecondaryIndex.builder().indexName(name).keySchema(key(hash, KeyType.HASH), key(range, KeyType.RANGE))
                .projection(p -> p.projectionType(attributes)).build();
    }

    private static AttributeDefinition string(String name) {
        return AttributeDefinition.builder().attributeName(name).attributeType(ScalarAttributeType.S).build();
    }

    private static KeySchemaElement key(String name, KeyType type) {
        return KeySchemaElement.builder().attributeName(name).keyType(type).build();
    }
}
