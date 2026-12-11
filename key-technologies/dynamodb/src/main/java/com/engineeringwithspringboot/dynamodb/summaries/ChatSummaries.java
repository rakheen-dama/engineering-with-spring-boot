package com.engineeringwithspringboot.dynamodb.summaries;

import static com.engineeringwithspringboot.dynamodb.summaries.SummariesSchema.SUMMARIES;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;

/** The {@code chat-summaries} table: one item per chat with its message count and last message. */
@Component
public class ChatSummaries {

    public record Summary(String chatId, long messageCount, String lastMessageId, String lastText) {
    }

    private static final String COUNT_AND_LAST =
            "SET message_count = if_not_exists(message_count, :zero) + :one, last_message_id = :id, last_text = :text";

    private final DynamoDbClient dynamoDb;

    ChatSummaries(DynamoDbClient dynamoDb) {
        this.dynamoDb = dynamoDb;
    }

    /** dual-write: count the message, whatever came before. */
    void add(String chatId, String messageId, String text) {
        dynamoDb.updateItem(b -> b.tableName(SUMMARIES).key(key(chatId))
                .updateExpression(COUNT_AND_LAST)
                .expressionAttributeValues(values(messageId, text)));
    }

    /**
     * stream: count the message only if this stream record is newer than the last one applied to this chat, so
     * a record read again after a crash (delivery is at least once) fails the condition instead of being counted
     * twice. Sequence numbers are compared as zero-padded strings, which orders them like the numbers they are.
     * <p>
     * DynamoDB promises stream order per item, and every message is its own item. Comparing per chat relies on
     * more: that one chat's records reach the projector in sequence-number order. They share a partition key,
     * so in practice they share a shard lineage, which the projector reads in order, parents first (README,
     * known limits). Deduplicating on the message id instead would rely on nothing but at-least-once delivery.
     */
    boolean addOnce(String chatId, String messageId, String text, String sequenceNumber) {
        var seq = "%40s".formatted(sequenceNumber).replace(' ', '0');
        var values = new HashMap<>(values(messageId, text));
        values.put(":seq", AttributeValue.fromS(seq));
        try {
            dynamoDb.updateItem(b -> b.tableName(SUMMARIES).key(key(chatId))
                    .updateExpression(COUNT_AND_LAST + ", last_seq = :seq")
                    .conditionExpression("attribute_not_exists(last_seq) OR last_seq < :seq")
                    .expressionAttributeValues(values));
            return true;
        } catch (ConditionalCheckFailedException alreadyApplied) {
            return false;
        }
    }

    public Optional<Summary> summary(String chatId) {
        var item = dynamoDb.getItem(b -> b.tableName(SUMMARIES).key(key(chatId)).consistentRead(true)).item();
        if (item == null || item.isEmpty()) return Optional.empty();
        return Optional.of(new Summary(chatId, Long.parseLong(item.get("message_count").n()),
                item.get("last_message_id").s(), item.get("last_text").s()));
    }

    private static Map<String, AttributeValue> key(String chatId) {
        return Map.of("chat_id", AttributeValue.fromS(chatId));
    }

    private static Map<String, AttributeValue> values(String messageId, String text) {
        return Map.of(":zero", AttributeValue.fromN("0"), ":one", AttributeValue.fromN("1"),
                ":id", AttributeValue.fromS(messageId), ":text", AttributeValue.fromS(text));
    }
}
