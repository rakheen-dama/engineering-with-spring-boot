package com.engineeringwithspringboot.cassandra.messages;

import java.time.Instant;

/** A chat message. {@code messageId} is whatever the strategy's clustering key is, as text. */
public record Message(long channelId, String messageId, long authorId, String content, Instant sentAt) {
}
