package com.engineeringwithspringboot.cassandra.channels;

public record ChannelMessage(long channelId, long messageId, long authorId, String content) {
}
