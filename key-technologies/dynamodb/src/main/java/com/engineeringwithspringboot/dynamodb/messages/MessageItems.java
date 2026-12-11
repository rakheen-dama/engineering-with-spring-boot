package com.engineeringwithspringboot.dynamodb.messages;

import java.util.HashMap;
import java.util.Map;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/**
 * The {@code messages} table, shared by episodes 1-3: partition key {@code chat_id}, sort key {@code message_id}.
 * {@code attachments} is written only when it is above zero, so the episode 3 index holds only messages that
 * have some (a sparse index).
 */
public final class MessageItems {

    public static final String TABLE = "messages";
    /**
     * timestamp-key's own copy of the same shape, no indexes. Its decimal-millisecond ids ("1796993990171") and
     * UUIDv7 ids ("01a26530-...") don't sort together, so the two strategies never share a chat.
     */
    public static final String TIMESTAMP_TABLE = "messages-timestamp-key";
    /** Episode 2: partition key {@code user_id}, sort key {@code message_id}. */
    public static final String BY_USER = "by-user";
    /** Episode 3: same partition key, sort key {@code attachments}. */
    public static final String BY_ATTACHMENTS = "by-attachments";

    public static Map<String, AttributeValue> item(Message m) {
        var item = new HashMap<String, AttributeValue>();
        item.put("chat_id", s(m.chatId()));
        item.put("message_id", s(m.messageId()));
        item.put("user_id", s(m.userId()));
        item.put("text", s(m.text()));
        if (m.attachments() > 0) item.put("attachments", n(m.attachments()));
        return item;
    }

    public static Message message(Map<String, AttributeValue> item) {
        var attachments = item.get("attachments");
        return new Message(item.get("chat_id").s(), item.get("message_id").s(), item.get("user_id").s(),
                item.get("text").s(), attachments == null ? 0 : Integer.parseInt(attachments.n()));
    }

    public static Map<String, AttributeValue> key(String chatId, String messageId) {
        return Map.of("chat_id", s(chatId), "message_id", s(messageId));
    }

    public static AttributeValue s(String value) {
        return AttributeValue.fromS(value);
    }

    public static AttributeValue n(long value) {
        return AttributeValue.fromN(Long.toString(value));
    }

    private MessageItems() {
    }
}
