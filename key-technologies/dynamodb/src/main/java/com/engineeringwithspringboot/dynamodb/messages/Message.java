package com.engineeringwithspringboot.dynamodb.messages;

/** One chat message. {@code attachments} is 0 when the message has none. */
public record Message(String chatId, String messageId, String userId, String text, int attachments) {
}
