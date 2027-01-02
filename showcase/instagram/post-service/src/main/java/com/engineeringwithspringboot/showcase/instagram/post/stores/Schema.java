package com.engineeringwithspringboot.showcase.instagram.post.stores;

import com.engineeringwithspringboot.showcase.instagram.post.relay.StreamRelay;
import java.util.List;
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

/** This service's tables (contracts/dynamodb.md). {@link Tables} creates them. */
@Configuration(proxyBeanMethods = false)
public class Schema {

    public static final String POSTS = "posts";
    public static final String BY_AUTHOR = "by-author";
    public static final String DRAFTS = "drafts";
    public static final String BY_OWNER = "by-owner";
    public static final String BY_OPEN = "by-open";

    @Bean
    CreateTableRequest posts() {
        return CreateTableRequest.builder().tableName(POSTS).billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(text("post_id"), text("author_id"))
                .keySchema(key("post_id", KeyType.HASH))
                .globalSecondaryIndexes(index(BY_AUTHOR, "author_id", "post_id", ProjectionType.KEYS_ONLY))
                .streamSpecification(s -> s.streamEnabled(true).streamViewType(StreamViewType.NEW_IMAGE)).build();
    }

    @Bean
    CreateTableRequest drafts() {
        return CreateTableRequest.builder().tableName(DRAFTS).billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(text("draft_id"), text("owner_id"), number("created_at"), text("open_status"), number("changed_at"))
                .keySchema(key("draft_id", KeyType.HASH))
                .globalSecondaryIndexes(index(BY_OWNER, "owner_id", "created_at", ProjectionType.ALL),
                        index(BY_OPEN, "open_status", "changed_at", ProjectionType.ALL)).build();
    }

    @Bean
    CreateTableRequest streamPositions() {
        return StreamRelay.positions();
    }

    @Bean
    Tables.Expiring expiringDrafts() {
        return new Tables.Expiring(DRAFTS, "expires_at");
    }

    private static GlobalSecondaryIndex index(String name, String hash, String range, ProjectionType projection) {
        return GlobalSecondaryIndex.builder().indexName(name).keySchema(List.of(key(hash, KeyType.HASH), key(range, KeyType.RANGE)))
                .projection(p -> p.projectionType(projection)).build();
    }

    private static AttributeDefinition text(String name) {
        return AttributeDefinition.builder().attributeName(name).attributeType(ScalarAttributeType.S).build();
    }

    private static AttributeDefinition number(String name) {
        return AttributeDefinition.builder().attributeName(name).attributeType(ScalarAttributeType.N).build();
    }

    private static KeySchemaElement key(String name, KeyType type) {
        return KeySchemaElement.builder().attributeName(name).keyType(type).build();
    }
}
