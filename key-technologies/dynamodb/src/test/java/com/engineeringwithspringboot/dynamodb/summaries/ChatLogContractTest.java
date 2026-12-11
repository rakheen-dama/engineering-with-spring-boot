package com.engineeringwithspringboot.dynamodb.summaries;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.dynamodb.DynamoDbIntegrationTest;
import com.engineeringwithspringboot.dynamodb.Faults;
import com.engineeringwithspringboot.dynamodb.SimulatedCrash;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.Select;

/**
 * Episode 8: once everything has settled, a chat's summary agrees with its log: the message count is what a
 * strongly consistent Query of the log counts, and the last message is the log's newest (greatest sort key).
 */
@DynamoDbIntegrationTest
public abstract class ChatLogContractTest {

    @Autowired Map<String, ChatLog> strategies;
    @Autowired ChatSummaries summaries;
    @Autowired StreamProjector projector;
    @Autowired Faults faults;
    @Autowired DynamoDbClient dynamoDb;

    protected abstract String strategy();

    ChatLog chatLog() {
        return strategies.get(strategy());
    }

    @Test
    void theSummaryMatchesTheLogAfterACrashBetweenWrites() {
        var chat = "chat-" + UUID.randomUUID();
        faults.crashAfterLogWrite(chat, "message 3");
        for (int i = 1; i <= 5; i++) {
            var text = "message " + i;
            if (i == 3) assertThatThrownBy(() -> chatLog().post(chat, "ana", text)).isInstanceOf(SimulatedCrash.class);
            else chatLog().post(chat, "ana", text);
        }

        assertSummaryMatchesLog(chat);
    }

    @Test
    void aRecordReadTwiceIsCountedOnce() {
        var chat = "chat-" + UUID.randomUUID();
        var before = projector.stats();
        faults.crashProjectorAfter(chat, 2);
        for (int i = 1; i <= 4; i++) chatLog().post(chat, "ana", "message " + i);

        assertSummaryMatchesLog(chat);
        replayed(before, projector.stats());
    }

    /** A strategy that reads the stream checks here that the crash really made it read a record twice. */
    protected void replayed(StreamProjector.Stats before, StreamProjector.Stats after) {
    }

    void assertSummaryMatchesLog(String chat) {
        projector.awaitDrained(Duration.ofSeconds(10));
        var summary = summaries.summary(chat).orElseThrow();

        assertThat(summary.messageCount())
                .as("summary message_count vs messages in %s; projector so far: %s", chatLog().table(), projector.stats())
                .isEqualTo((long) messagesInLog(chat));
        assertThat(summary.lastMessageId()).as("summary's last message vs the log's newest").isEqualTo(newestInLog(chat));
    }

    int messagesInLog(String chat) {
        return dynamoDb.query(b -> b.tableName(chatLog().table()).keyConditionExpression("chat_id = :chat")
                .expressionAttributeValues(Map.of(":chat", AttributeValue.fromS(chat))).consistentRead(true)
                .select(Select.COUNT)).count();
    }

    String newestInLog(String chat) {
        return dynamoDb.query(b -> b.tableName(chatLog().table()).keyConditionExpression("chat_id = :chat")
                .expressionAttributeValues(Map.of(":chat", AttributeValue.fromS(chat))).consistentRead(true)
                .scanIndexForward(false).limit(1)).items().getFirst().get("message_id").s();
    }
}
