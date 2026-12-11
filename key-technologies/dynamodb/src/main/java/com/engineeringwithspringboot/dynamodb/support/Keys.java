package com.engineeringwithspringboot.dynamodb.support;

import software.amazon.awssdk.services.dynamodb.model.*;

/** Short builders for table definitions. */
public final class Keys {

    public static AttributeDefinition attribute(String name, ScalarAttributeType type) {
        return AttributeDefinition.builder().attributeName(name).attributeType(type).build();
    }

    public static KeySchemaElement hash(String name) {
        return KeySchemaElement.builder().attributeName(name).keyType(KeyType.HASH).build();
    }

    public static KeySchemaElement range(String name) {
        return KeySchemaElement.builder().attributeName(name).keyType(KeyType.RANGE).build();
    }

    /** A table keyed by one string attribute, billed per request. */
    public static CreateTableRequest simpleTable(String name, String partitionKey) {
        return CreateTableRequest.builder()
                .tableName(name)
                .billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(attribute(partitionKey, ScalarAttributeType.S))
                .keySchema(hash(partitionKey))
                .build();
    }

    /** A table keyed by two string attributes (partition key and sort key), billed per request. */
    public static CreateTableRequest compositeTable(String name, String partitionKey, String sortKey) {
        return CreateTableRequest.builder()
                .tableName(name)
                .billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(attribute(partitionKey, ScalarAttributeType.S), attribute(sortKey, ScalarAttributeType.S))
                .keySchema(hash(partitionKey), range(sortKey))
                .build();
    }

    private Keys() {
    }
}
