package com.engineeringwithspringboot.dynamodb.messages;

import com.engineeringwithspringboot.dynamodb.support.UuidV7;
import java.time.InstantSource;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/**
 * Episode 1 ✅: the sort key is a UUIDv7. It starts with the time in milliseconds, so a chat still sorts by
 * time, and ends in 74 random bits, so two messages in the same millisecond get different keys.
 */
@Component("uuidv7-key")
class UuidV7Key extends ChatMessages {

    private final InstantSource clock;

    UuidV7Key(DynamoDbClient dynamoDb, InstantSource clock) {
        super(dynamoDb, MessageItems.TABLE);
        this.clock = clock;
    }

    @Override
    protected String nextMessageId() {
        return UuidV7.next(clock);
    }
}
