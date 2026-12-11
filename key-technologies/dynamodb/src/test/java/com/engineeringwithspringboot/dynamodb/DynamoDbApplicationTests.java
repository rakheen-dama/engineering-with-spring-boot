package com.engineeringwithspringboot.dynamodb;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

@DynamoDbIntegrationTest
class DynamoDbApplicationTests {

    @Autowired DynamoDbClient dynamoDb;

    @Test
    void reachesDynamoDbLocal() {
        assertThat(dynamoDb.listTables().tableNames()).isNotNull();
    }
}
