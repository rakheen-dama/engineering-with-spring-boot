package com.engineeringwithspringboot.jobscheduler.schedule;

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

/** schedule-service's tables. */
@Configuration
public class Schema {

    /** The definitions: what to do, with what, and by which schedule. */
    public static final String JOBS = "jobs";
    /** One item for each time a job runs. Partition: the hour it is due (and a shard); sorted by due time. */
    public static final String RUNS = "runs";
    /** The same runs by user, for "how are my jobs doing?" */
    public static final String BY_USER = "by-user";
    /** Which watcher looks after which shard, and how far it has got. */
    public static final String SHARDS = "watcher-shards";

    @Bean
    CreateTableRequest jobsTable() {
        return table(JOBS).attributeDefinitions(string("job_id")).keySchema(key("job_id", KeyType.HASH)).build();
    }

    @Bean
    CreateTableRequest runsTable() {
        return table(RUNS).attributeDefinitions(string("due_hour"), string("due_job"), string("user_id"))
                .keySchema(key("due_hour", KeyType.HASH), key("due_job", KeyType.RANGE))
                .globalSecondaryIndexes(GlobalSecondaryIndex.builder().indexName(BY_USER)
                        .keySchema(key("user_id", KeyType.HASH), key("due_job", KeyType.RANGE))
                        .projection(p -> p.projectionType(ProjectionType.ALL)).build())
                .build();
    }

    @Bean
    CreateTableRequest shardsTable() {
        return table(SHARDS).attributeDefinitions(string("name")).keySchema(key("name", KeyType.HASH)).build();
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
