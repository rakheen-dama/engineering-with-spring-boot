package com.engineeringwithspringboot.newsfeed.posts;

import com.engineeringwithspringboot.newsfeed.posts.stream.StreamRelay;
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

/** post-service's tables. The post id starts with the time, so it is the by-author index's sort key as well. */
@Configuration
class Schema {

    @Bean
    CreateTableRequest postsTable() {
        return CreateTableRequest.builder().tableName(PostStore.TABLE).billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(string("post_id"), string("author_id"))
                .keySchema(key("post_id", KeyType.HASH))
                // Keys only: the index answers "which posts", the text is read by id.
                .globalSecondaryIndexes(GlobalSecondaryIndex.builder().indexName(PostStore.BY_AUTHOR)
                        .keySchema(key("author_id", KeyType.HASH), key("post_id", KeyType.RANGE))
                        .projection(p -> p.projectionType(ProjectionType.KEYS_ONLY)).build())
                .streamSpecification(s -> s.streamEnabled(true).streamViewType(StreamViewType.NEW_IMAGE))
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
