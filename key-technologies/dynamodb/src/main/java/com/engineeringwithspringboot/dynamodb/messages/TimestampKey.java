package com.engineeringwithspringboot.dynamodb.messages;

import java.time.InstantSource;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/**
 * Episode 1 ❌: the sort key is the time in milliseconds, zero-padded so it sorts as a string. It sorts
 * nicely and looks unique, until two messages land in the same chat in the same millisecond: the second
 * PutItem has the same key and silently replaces the first.
 */
@Component("timestamp-key")
class TimestampKey extends ChatMessages {

    private final InstantSource clock;

    TimestampKey(DynamoDbClient dynamoDb, InstantSource clock) {
        super(dynamoDb, MessageItems.TIMESTAMP_TABLE);
        this.clock = clock;
    }

    @Override
    protected String nextMessageId() {
        return "%013d".formatted(clock.millis());
    }
}
