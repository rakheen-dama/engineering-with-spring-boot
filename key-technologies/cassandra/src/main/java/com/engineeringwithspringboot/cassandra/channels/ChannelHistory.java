package com.engineeringwithspringboot.cassandra.channels;

import java.util.List;

/**
 * Episode 9: Discord's messages. A channel's history is read newest first, a page at a time, scrolling back from
 * the latest message ({@code before == null}) or from the oldest message on screen.
 */
public interface ChannelHistory {

    /** Stores messages that already have ids (a busy channel's history, imported). */
    void store(List<ChannelMessage> messages);

    List<ChannelMessage> page(long channelId, Long before, int limit);

    /** The table, for tests that ask Cassandra how big its partitions are. */
    String table();
}
