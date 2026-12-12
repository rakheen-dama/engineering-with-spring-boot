package com.engineeringwithspringboot.cassandra.authors;

import com.engineeringwithspringboot.cassandra.messages.Message;
import java.util.List;

/**
 * Episode 2: messages live in one partition per channel (episode 1). A second question, "this user's latest
 * messages, in any channel", doesn't name a channel. The strategies answer it three ways.
 */
public interface AuthorHistory {

    Message post(long channelId, long authorId, String content);

    /** The author's latest messages across all channels, newest first. */
    List<Message> latest(long authorId, int limit);
}
