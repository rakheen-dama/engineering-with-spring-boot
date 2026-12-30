package com.engineeringwithspringboot.jobscheduler.schedule.aws;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.ResourceInUseException;

/** Creates every table declared as a {@link CreateTableRequest} bean, before anything that reads one starts. */
@Component
class Tables implements SmartInitializingSingleton {

    private final DynamoDbClient dynamoDb;
    private final ObjectProvider<CreateTableRequest> tables;

    Tables(DynamoDbClient dynamoDb, ObjectProvider<CreateTableRequest> tables) {
        this.dynamoDb = dynamoDb;
        this.tables = tables;
    }

    @Override
    public void afterSingletonsInstantiated() {
        var existing = dynamoDb.listTablesPaginator(b -> { }).tableNames().stream().toList();
        tables.stream().forEach(table -> {
            if (!existing.contains(table.tableName())) {
                try {
                    dynamoDb.createTable(table);
                } catch (ResourceInUseException alreadyCreated) {
                    // another instance was first
                }
            }
            dynamoDb.waiter().waitUntilTableExists(b -> b.tableName(table.tableName()));
        });
    }
}
