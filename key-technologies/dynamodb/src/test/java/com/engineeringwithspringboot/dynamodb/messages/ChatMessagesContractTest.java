package com.engineeringwithspringboot.dynamodb.messages;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.dynamodb.DynamoDbIntegrationTest;
import com.engineeringwithspringboot.dynamodb.TestClock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.Select;

/** Episode 1: every message posted is a message stored, and a page comes back newest first. */
@DynamoDbIntegrationTest
public abstract class ChatMessagesContractTest {

    @Autowired Map<String, ChatMessages> strategies;
    @Autowired DynamoDbClient dynamoDb;
    @Autowired TestClock clock;

    protected abstract String strategy();

    ChatMessages messages() {
        return strategies.get(strategy());
    }

    @AfterEach
    void releaseClock() {
        clock.release();
    }

    @Test
    void twoMessagesInTheSameMillisecondAreBothStored() {
        var chat = "chat-" + UUID.randomUUID();
        clock.freeze(Instant.parse("2026-12-11T09:00:00.123Z"));
        var first = messages().post(chat, "ana", "on my way", 0).message();
        var second = messages().post(chat, "ben", "me too", 0).message();

        assertThat(storedIn(chat))
                .as("messages stored after two posts in one millisecond (Query Select=COUNT). Sort keys: %s and %s;"
                        + " a PutItem with an existing key replaces that item", first.messageId(), second.messageId())
                .isEqualTo(2);
    }

    @Test
    void aPageComesBackNewestFirst() {
        var chat = "chat-" + UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            clock.freeze(Instant.parse("2026-12-11T09:00:00Z").plusSeconds(i));
            messages().post(chat, "ana", "message " + i, 0);
        }

        var page = messages().newest(chat, 3);

        assertThat(page.value()).extracting(Message::text).containsExactly("message 4", "message 3", "message 2");
        assertThat(page.scanned()).as("items read for a page of 3").isEqualTo(3);
    }

    int storedIn(String chat) {
        return dynamoDb.query(b -> b
                .tableName(messages().table())
                .keyConditionExpression("chat_id = :chat")
                .expressionAttributeValues(Map.of(":chat", AttributeValue.fromS(chat)))
                .consistentRead(true)
                .select(Select.COUNT)).count();
    }
}
