package com.engineeringwithspringboot.dynamodb.attachments;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.dynamodb.DynamoDbIntegrationTest;
import com.engineeringwithspringboot.dynamodb.messages.ChatMessages;
import com.engineeringwithspringboot.dynamodb.messages.Message;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Episode 3: the top k of a chat by attachment count, reading k items, not the whole chat. */
@DynamoDbIntegrationTest
public abstract class MostAttachedContractTest {

    static final int MESSAGES = 40;
    static final int K = 3;

    @Autowired Map<String, MostAttached> strategies;
    @Autowired Map<String, ChatMessages> chats;

    protected abstract String strategy();

    @Test
    void readsTheTopKAndNothingElse() {
        var chat = "chat-" + UUID.randomUUID();
        for (int i = 0; i < MESSAGES; i++) {
            int attachments = (i * 7) % MESSAGES;       // 0..39, each once, in scrambled order
            chats.get("uuidv7-key").post(chat, "ana", "message " + i, attachments);
        }

        var read = strategies.get(strategy()).top(chat, K);

        assertThat(read.value()).extracting(Message::attachments).containsExactly(39, 38, 37);
        assertThat(read.scanned())
                .as("items DynamoDB read (ScannedCount) for the top %d of a %d-message chat; %.1f read units",
                        K, MESSAGES, read.capacity())
                .isLessThanOrEqualTo(K);
    }
}
