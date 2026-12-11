package com.engineeringwithspringboot.dynamodb.support;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.ResourceInUseException;

/**
 * Creates every table declared as a {@link CreateTableRequest} bean, the way Kafka topics are declared as
 * {@code NewTopic} beans. DynamoDB has no schema beyond the key attributes and indexes, so this is all the
 * "migration" there is. Runs before any lifecycle bean starts (the episode 8 projector needs its table).
 */
@Component
public class Tables implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(Tables.class);

    private final DynamoDbClient dynamoDb;
    private final ObjectProvider<CreateTableRequest> tables;

    Tables(DynamoDbClient dynamoDb, ObjectProvider<CreateTableRequest> tables) {
        this.dynamoDb = dynamoDb;
        this.tables = tables;
    }

    @Override
    public void afterSingletonsInstantiated() {
        var existing = dynamoDb.listTablesPaginator(b -> {}).tableNames().stream().toList();
        tables.orderedStream().forEach(table -> {
            if (!existing.contains(table.tableName())) {
                try {
                    dynamoDb.createTable(table);
                } catch (ResourceInUseException alreadyCreated) {
                    // another instance created it first
                }
            }
            dynamoDb.waiter().waitUntilTableExists(b -> b.tableName(table.tableName()));
        });
        log.info("DynamoDB tables ready: {}", tables.orderedStream().map(CreateTableRequest::tableName).toList());
    }
}
