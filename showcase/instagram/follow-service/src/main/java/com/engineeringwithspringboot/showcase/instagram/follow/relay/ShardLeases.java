package com.engineeringwithspringboot.showcase.instagram.follow.relay;

import java.time.Duration;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

/**
 * Who reads which shard of a stream, and how far: the table {@code stream-positions} (contracts/dynamodb.md, "The relay").
 */
final class ShardLeases {

    static final String TABLE = "stream-positions";
    static final Duration LEASE = Duration.ofSeconds(10);
    private static final String MINE = "lease_owner = :me";

    /** {@code position}: the last record the queue has taken, or null. {@code free}: nobody else holds the shard. */
    record Row(String position, boolean finished, boolean free) {
    }

    private final DynamoDbClient dynamoDb;
    private final InstantSource clock;
    private final String me = UUID.randomUUID().toString();

    ShardLeases(DynamoDbClient dynamoDb, InstantSource clock) {
        this.dynamoDb = dynamoDb;
        this.clock = clock;
    }

    static CreateTableRequest table() {
        return CreateTableRequest.builder().tableName(TABLE).billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(AttributeDefinition.builder().attributeName("shard").attributeType(ScalarAttributeType.S).build())
                .keySchema(KeySchemaElement.builder().attributeName("shard").keyType(KeyType.HASH).build()).build();
    }

    Row look(String shard) {
        return row(dynamoDb.getItem(b -> b.tableName(TABLE).key(key(shard)).consistentRead(true)).item());
    }

    /** What is saved about the shard, if it is this relay's now; else empty. */
    Optional<Row> take(String shard) {
        return write(shard, "SET lease_owner = :me, lease_until = :until",
                "attribute_not_exists(lease_owner) OR lease_until < :now OR lease_owner = :me",
                Map.of(":until", until(), ":now", number(clock.millis()))).map(this::row);
    }

    /** {@code position}: how far it is now, or null for "no further". False: the shard is somebody else's. */
    boolean keep(String shard, String position) {
        return position == null
                ? write(shard, "SET lease_until = :until", MINE, Map.of(":until", until())).isPresent()
                : write(shard, "SET lease_until = :until, #position = :position", MINE,
                        Map.of(":until", until(), ":position", AttributeValue.fromS(position))).isPresent();
    }

    /** Read to its end: nobody needs to look at it again. */
    boolean finish(String shard) {
        return write(shard, "SET finished = :true", MINE, Map.of(":true", AttributeValue.fromBool(true))).isPresent();
    }

    void giveBack(String shard) {
        write(shard, "SET lease_until = :gone", MINE, Map.of(":gone", number(0)));
    }

    /** The row as it is afterwards; empty: the condition failed. */
    private Optional<Map<String, AttributeValue>> write(String shard, String update, String condition, Map<String, AttributeValue> values) {
        var all = new HashMap<>(values);
        all.put(":me", AttributeValue.fromS(me));
        try {
            return Optional.of(dynamoDb.updateItem(b -> b.tableName(TABLE).key(key(shard)).updateExpression(update).conditionExpression(condition)
                    .expressionAttributeNames(update.contains("#position") ? Map.of("#position", "position") : null)
                    .expressionAttributeValues(all).returnValues(ReturnValue.ALL_NEW)).attributes());
        } catch (ConditionalCheckFailedException e) {
            return Optional.empty();
        }
    }

    private Row row(Map<String, AttributeValue> row) {
        var owner = row.get("lease_owner");
        boolean free = owner == null || owner.s().equals(me) || Long.parseLong(row.get("lease_until").n()) < clock.millis();
        return new Row(row.containsKey("position") ? row.get("position").s() : null, row.containsKey("finished"), free);
    }

    private AttributeValue until() {
        return number(clock.millis() + LEASE.toMillis());
    }

    private static AttributeValue number(long number) {
        return AttributeValue.fromN(Long.toString(number));
    }

    private static Map<String, AttributeValue> key(String shard) {
        return Map.of("shard", AttributeValue.fromS(shard));
    }
}
