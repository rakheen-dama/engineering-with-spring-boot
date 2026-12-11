package com.engineeringwithspringboot.dynamodb.summaries;

import com.engineeringwithspringboot.dynamodb.messages.Message;

/**
 * Episode 8: post a message to a chat's log, and keep the chat's summary (message count, last message) in
 * {@code chat-summaries} in step with it. Strategies differ in who updates the summary.
 */
public interface ChatLog {

    /** The log table this strategy writes; the contract counts the messages in it. */
    String table();

    Message post(String chatId, String userId, String text);
}
