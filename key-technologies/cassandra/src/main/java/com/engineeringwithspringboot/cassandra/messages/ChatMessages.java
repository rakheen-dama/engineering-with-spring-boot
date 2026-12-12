package com.engineeringwithspringboot.cassandra.messages;

import java.util.List;

/**
 * Episode 1: post a message to a channel, read the channel's latest page. One partition per channel; the
 * strategies differ only in the clustering key that orders (and identifies) messages within it.
 */
public interface ChatMessages {

    /** The table the strategy writes, for tests that count its rows. */
    String table();

    Message post(long channelId, long authorId, String content);

    List<Message> latest(long channelId, int limit);
}
