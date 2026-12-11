package com.engineeringwithspringboot.dynamodb.messages;

import static com.engineeringwithspringboot.dynamodb.messages.MessageItems.*;

import com.engineeringwithspringboot.dynamodb.support.Capacity;
import com.engineeringwithspringboot.dynamodb.support.Read;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.ConsumedCapacity;
import software.amazon.awssdk.services.dynamodb.model.ReturnConsumedCapacity;

/**
 * Episode 1: post a message, page a chat newest-first. The strategies differ only in how they make the sort
 * key, {@link #nextMessageId()}. Everything else is the same PutItem and Query.
 */
public abstract class ChatMessages {

    /** The stored message, and the capacity DynamoDB charged per table and index. */
    public record Posted(Message message, ConsumedCapacity consumed) {
    }

    protected final DynamoDbClient dynamoDb;
    private final String table;

    protected ChatMessages(DynamoDbClient dynamoDb, String table) {
        this.dynamoDb = dynamoDb;
        this.table = table;
    }

    public String table() {
        return table;
    }

    protected abstract String nextMessageId();

    /** A plain PutItem: if an item with the same key exists, it is replaced without a word. */
    public Posted post(String chatId, String userId, String text, int attachments) {
        var message = new Message(chatId, nextMessageId(), userId, text, attachments);
        var response = dynamoDb.putItem(b -> b
                .tableName(table)
                .item(item(message))
                .returnConsumedCapacity(ReturnConsumedCapacity.INDEXES));
        return new Posted(message, response.consumedCapacity());
    }

    /** One Query: the chat's partition, read backwards along the sort key. */
    public Read<List<Message>> newest(String chatId, int limit) {
        var response = dynamoDb.query(b -> b
                .tableName(table)
                .keyConditionExpression("chat_id = :chat")
                .expressionAttributeValues(Map.of(":chat", s(chatId)))
                .scanIndexForward(false)
                .limit(limit)
                .returnConsumedCapacity(ReturnConsumedCapacity.TOTAL));
        return new Read<>(response.items().stream().map(MessageItems::message).toList(),
                response.count(), response.scannedCount(), Capacity.units(response.consumedCapacity()));
    }

    /** GetItem by the full key. Consistency is chosen per request: strong costs twice the read units. */
    public Read<Optional<Message>> get(String chatId, String messageId, boolean consistent) {
        var response = dynamoDb.getItem(b -> b
                .tableName(table)
                .key(key(chatId, messageId))
                .consistentRead(consistent)
                .returnConsumedCapacity(ReturnConsumedCapacity.TOTAL));
        var found = response.hasItem() && !response.item().isEmpty();
        return new Read<>(found ? Optional.of(message(response.item())) : Optional.empty(),
                found ? 1 : 0, found ? 1 : 0, Capacity.units(response.consumedCapacity()));
    }
}
