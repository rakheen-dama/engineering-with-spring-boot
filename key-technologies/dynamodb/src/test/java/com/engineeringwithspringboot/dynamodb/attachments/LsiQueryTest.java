package com.engineeringwithspringboot.dynamodb.attachments;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class LsiQueryTest extends MostAttachedContractTest {

    @Override
    protected String strategy() {
        return "lsi";
    }

    /** One Query response stops at 1 MB read: 150 messages of 9 KB don't fit, so the top 130 takes a second page. */
    @Test
    void aTopKLargerThanOneResponseStillReturnsK() {
        var chat = "chat-" + UUID.randomUUID();
        for (int i = 1; i <= 150; i++) chats.get("uuidv7-key").post(chat, "ana", "x".repeat(9_000), i);

        var top = strategies.get(strategy()).top(chat, 130);

        assertThat(top.returned()).isEqualTo(130);
        assertThat(top.value().getFirst().attachments()).isEqualTo(150);
        assertThat(top.value().getLast().attachments()).isEqualTo(21);
        assertThat(top.scanned()).as("items read").isEqualTo(130);
    }
}
