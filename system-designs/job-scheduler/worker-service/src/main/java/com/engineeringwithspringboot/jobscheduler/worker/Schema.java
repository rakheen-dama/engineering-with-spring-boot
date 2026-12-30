package com.engineeringwithspringboot.jobscheduler.worker;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

/** worker-service's tables. */
@Configuration
public class Schema {

    /** Which run of a job is going, for jobs that want one at a time (episode 3c). */
    public static final String LOCKS = "job-locks";
    /** Runs that have been done; only episode 10's {@code check-table} ❌ uses it. */
    public static final String DONE = "done-runs";

    @Bean
    CreateTableRequest jobLocksTable() {
        return table(LOCKS, "job_id");
    }

    @Bean
    CreateTableRequest doneRunsTable() {
        return table(DONE, "run_id");
    }

    private static CreateTableRequest table(String name, String key) {
        return CreateTableRequest.builder().tableName(name).billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(AttributeDefinition.builder().attributeName(key)
                        .attributeType(ScalarAttributeType.S).build())
                .keySchema(KeySchemaElement.builder().attributeName(key).keyType(KeyType.HASH).build()).build();
    }
}
