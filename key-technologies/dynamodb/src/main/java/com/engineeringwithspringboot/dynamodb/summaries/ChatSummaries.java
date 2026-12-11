package com.engineeringwithspringboot.dynamodb.summaries;

import static com.engineeringwithspringboot.dynamodb.summaries.SummariesSchema.APPLIED;
import static com.engineeringwithspringboot.dynamodb.summaries.SummariesSchema.SUMMARIES;

import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;

/**
 * The {@code chat-summaries} table: one item per chat with its message count and last message. The last message
 * is the one with the greatest id; ids are UUIDv7s, so that is the newest, whatever order updates arrive in.
 */
@Component
public class ChatSummaries {

    public record Summary(String chatId, long messageCount, String lastMessageId, String lastText) {
    }

    private static final Map<String, AttributeValue> ONE = Map.of(":one", AttributeValue.fromN("1"));

    private final DynamoDbClient dynamoDb;

    ChatSummaries(DynamoDbClient dynamoDb) {
        this.dynamoDb = dynamoDb;
    }

    /** dual-write: count the message, whatever came before. */
    void add(String chatId, String messageId, String text) {
        dynamoDb.updateItem(b -> b.tableName(SUMMARIES).key(key(chatId))
                .updateExpression("ADD message_count :one").expressionAttributeValues(ONE));
        setLastIfNewer(chatId, messageId, text);
    }

    /**
     * stream: count the message once, however many times its stream record is read. Records reach a reader at least
     * once (a crash between applying and checkpointing reads one again), so the count goes up in a transaction with a
     * marker item for this message, written only if it doesn't exist yet. A record read again finds its marker and
     * the transaction is cancelled. This relies on nothing but at-least-once delivery: not on the order records
     * arrive in, which DynamoDB promises only per item. Returns false for a record already counted.
     */
    boolean addOnce(String chatId, String messageId, String text) {
        var marker = TransactWriteItem.builder().put(p -> p.tableName(APPLIED)
                .item(Map.of("chat_id", AttributeValue.fromS(chatId), "message_id", AttributeValue.fromS(messageId)))
                .conditionExpression("attribute_not_exists(chat_id)")).build();
        var count = TransactWriteItem.builder().update(u -> u.tableName(SUMMARIES).key(key(chatId))
                .updateExpression("ADD message_count :one").expressionAttributeValues(ONE)).build();
        boolean counted;
        try {
            dynamoDb.transactWriteItems(b -> b.transactItems(marker, count));
            counted = true;
        } catch (TransactionCanceledException cancelled) {
            if (!"ConditionalCheckFailed".equals(cancelled.cancellationReasons().getFirst().code())) throw cancelled;
            counted = false;   // the marker exists: this message was counted before
        }
        setLastIfNewer(chatId, messageId, text);   // idempotent, so a replay also finishes what a crash cut short
        return counted;
    }

    /** Move the last message forward only: a write that is older than the current last one changes nothing. */
    private void setLastIfNewer(String chatId, String messageId, String text) {
        try {
            dynamoDb.updateItem(b -> b.tableName(SUMMARIES).key(key(chatId))
                    .updateExpression("SET last_message_id = :id, last_text = :text")
                    .conditionExpression("attribute_not_exists(last_message_id) OR last_message_id < :id")
                    .expressionAttributeValues(Map.of(":id", AttributeValue.fromS(messageId), ":text", AttributeValue.fromS(text))));
        } catch (ConditionalCheckFailedException olderThanCurrent) {
            // a newer message is already the last one
        }
    }

    public Optional<Summary> summary(String chatId) {
        var item = dynamoDb.getItem(b -> b.tableName(SUMMARIES).key(key(chatId)).consistentRead(true)).item();
        if (item == null || item.isEmpty()) return Optional.empty();
        return Optional.of(new Summary(chatId,
                item.containsKey("message_count") ? Long.parseLong(item.get("message_count").n()) : 0,
                item.containsKey("last_message_id") ? item.get("last_message_id").s() : null,
                item.containsKey("last_text") ? item.get("last_text").s() : null));
    }

    private static Map<String, AttributeValue> key(String chatId) {
        return Map.of("chat_id", AttributeValue.fromS(chatId));
    }
}
