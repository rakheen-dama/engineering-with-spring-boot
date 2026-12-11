package com.engineeringwithspringboot.dynamodb.messages;

import static com.engineeringwithspringboot.dynamodb.messages.MessageItems.*;
import static com.engineeringwithspringboot.dynamodb.support.Keys.*;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.dynamodb.model.*;

/**
 * Only the key attributes are declared; every other attribute is whatever the item carries. The LSI is here
 * from the start because DynamoDB accepts local secondary indexes only in CreateTable. A GSI could be added
 * later with UpdateTable.
 */
@Configuration(proxyBeanMethods = false)
class MessagesSchema {

    @Bean
    CreateTableRequest messagesTimestampKeyTable() {
        return compositeTable(TIMESTAMP_TABLE, "chat_id", "message_id");
    }

    @Bean
    CreateTableRequest messagesTable() {
        return CreateTableRequest.builder()
                .tableName(TABLE)
                .billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(
                        attribute("chat_id", ScalarAttributeType.S),
                        attribute("message_id", ScalarAttributeType.S),
                        attribute("user_id", ScalarAttributeType.S),
                        attribute("attachments", ScalarAttributeType.N))
                .keySchema(hash("chat_id"), range("message_id"))
                .globalSecondaryIndexes(GlobalSecondaryIndex.builder()
                        .indexName(BY_USER)
                        .keySchema(hash("user_id"), range("message_id"))
                        .projection(p -> p.projectionType(ProjectionType.ALL))
                        .build())
                .localSecondaryIndexes(LocalSecondaryIndex.builder()
                        .indexName(BY_ATTACHMENTS)
                        .keySchema(hash("chat_id"), range("attachments"))
                        .projection(p -> p.projectionType(ProjectionType.ALL))
                        .build())
                .build();
    }
}
