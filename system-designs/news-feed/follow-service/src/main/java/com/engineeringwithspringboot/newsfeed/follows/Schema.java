package com.engineeringwithspringboot.newsfeed.follows;

import com.engineeringwithspringboot.newsfeed.follows.stream.StreamRelay;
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

/** follow-service's tables. */
@Configuration
class Schema {

    static final String FOLLOWS = "follows";
    static final String BY_FOLLOWEE = "by-followee";
    static final String ACCOUNTS = "accounts";
    static final String CELEBRITIES = "celebrities";

    /** One item per follow: "whom does she follow?" by its key, "who follows him?" by the index. */
    @Bean
    CreateTableRequest followsTable() {
        return CreateTableRequest.builder().tableName(FOLLOWS).billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(string("follower_id"), string("followee_id"))
                .keySchema(key("follower_id", KeyType.HASH), key("followee_id", KeyType.RANGE))
                .globalSecondaryIndexes(GlobalSecondaryIndex.builder().indexName(BY_FOLLOWEE)
                        .keySchema(key("followee_id", KeyType.HASH), key("follower_id", KeyType.RANGE))
                        .projection(p -> p.projectionType(ProjectionType.KEYS_ONLY)).build())
                .streamSpecification(s -> s.streamEnabled(true).streamViewType(StreamViewType.NEW_IMAGE))
                .build();
    }

    /** Follower counts. The index is sparse: only accounts with the {@code celebrity} attribute are in it. */
    @Bean
    CreateTableRequest accountsTable() {
        return CreateTableRequest.builder().tableName(ACCOUNTS).billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(string("user_id"), string("celebrity"))
                .keySchema(key("user_id", KeyType.HASH))
                .globalSecondaryIndexes(GlobalSecondaryIndex.builder().indexName(CELEBRITIES)
                        .keySchema(key("celebrity", KeyType.HASH), key("user_id", KeyType.RANGE))
                        .projection(p -> p.projectionType(ProjectionType.KEYS_ONLY)).build())
                .build();
    }

    @Bean
    CreateTableRequest streamPositionsTable() {
        return CreateTableRequest.builder().tableName(StreamRelay.POSITIONS).billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(string("shard")).keySchema(key("shard", KeyType.HASH)).build();
    }

    private static AttributeDefinition string(String name) {
        return AttributeDefinition.builder().attributeName(name).attributeType(ScalarAttributeType.S).build();
    }

    private static KeySchemaElement key(String name, KeyType type) {
        return KeySchemaElement.builder().attributeName(name).keyType(type).build();
    }
}
