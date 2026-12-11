package com.engineeringwithspringboot.dynamodb.byuser;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.dynamodb.DynamoDbIntegrationTest;
import com.engineeringwithspringboot.dynamodb.messages.ChatMessages;
import com.engineeringwithspringboot.dynamodb.messages.Message;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 2: find a user's messages and read only those. {@code ScannedCount} is the number of items DynamoDB
 * read (and charged for) before any filter; {@code Count} is what came back.
 */
@DynamoDbIntegrationTest
public abstract class SentMessagesContractTest {

    @Autowired Map<String, SentMessages> strategies;
    @Autowired Map<String, ChatMessages> chats;

    protected abstract String strategy();

    @Test
    void readsOnlyTheMessagesTheUserSent() {
        var run = UUID.randomUUID().toString();
        var ana = "ana-" + run;
        var messages = chats.get("uuidv7-key");
        for (int chat = 0; chat < 3; chat++) {
            messages.post("chat-%s-%d".formatted(run, chat), ana, "hello from ana " + chat, 0);
            for (int i = 0; i < 10; i++) messages.post("chat-%s-%d".formatted(run, chat), "ben-" + run, "reply " + i, 0);
        }

        // A GSI is updated asynchronously: poll until the index has caught up, then judge the read that saw it all.
        var read = await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(50))
                .until(() -> strategies.get(strategy()).sentBy(ana), r -> r.returned() == 3);

        assertThat(read.value()).extracting(Message::text)
                .containsExactlyInAnyOrder("hello from ana 0", "hello from ana 1", "hello from ana 2");
        assertThat(read.scanned())
                .as("items DynamoDB read (ScannedCount) to return %d; %.1f read units", read.returned(), read.capacity())
                .isEqualTo(read.returned());
    }
}
