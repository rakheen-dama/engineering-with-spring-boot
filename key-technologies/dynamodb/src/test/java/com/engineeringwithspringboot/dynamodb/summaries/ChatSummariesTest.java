package com.engineeringwithspringboot.dynamodb.summaries;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.dynamodb.DynamoDbIntegrationTest;
import com.engineeringwithspringboot.dynamodb.support.UuidV7;
import java.time.Instant;
import java.time.InstantSource;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 8: the projector's apply step. DynamoDB orders stream records per item only, so two messages of one chat
 * can arrive newest first (from sibling shards after a split); and any record can arrive twice.
 */
@DynamoDbIntegrationTest
class ChatSummariesTest {

    @Autowired ChatSummaries summaries;

    @Test
    void messagesArrivingOutOfOrderAreAllCountedAndTheNewestStaysLast() {
        var chat = "chat-" + UUID.randomUUID();
        var older = UuidV7.next(InstantSource.fixed(Instant.parse("2026-12-11T09:00:00Z")));
        var newer = UuidV7.next(InstantSource.fixed(Instant.parse("2026-12-11T09:00:01Z")));

        assertThat(summaries.addOnce(chat, newer, "second")).isTrue();
        assertThat(summaries.addOnce(chat, older, "first")).as("an older message arriving late is still new").isTrue();
        assertThat(summaries.addOnce(chat, older, "first")).as("the same record read again").isFalse();

        var summary = summaries.summary(chat).orElseThrow();
        assertThat(summary.messageCount()).isEqualTo(2);
        assertThat(summary.lastMessageId()).isEqualTo(newer);
        assertThat(summary.lastText()).isEqualTo("second");
    }

    /** A partition key can be 2,048 bytes; the marker for a message in such a chat must fit too. */
    @Test
    void aChatIdAsLongAsTheLogAllowsCanBeCounted() {
        var chat = "c".repeat(2_048 - 36) + UUID.randomUUID();   // 2,048 bytes
        var message = UuidV7.next(InstantSource.system());

        assertThat(summaries.addOnce(chat, message, "hello")).isTrue();
        assertThat(summaries.summary(chat).orElseThrow().messageCount()).isEqualTo(1);
    }
}
