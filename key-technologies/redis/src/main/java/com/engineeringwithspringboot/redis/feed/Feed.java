package com.engineeringwithspringboot.redis.feed;

import java.util.function.Consumer;

/**
 * Episode 9: push messages to subscribers who come and go (a phone loses signal, a pod restarts).
 * A listener remembers the last message it saw, so it can ask to resume after it.
 */
public interface Feed {

    record Message(String id, String text) {
    }

    interface Listener extends AutoCloseable {

        /** Id of the last message received, or null if the feed has no ids. */
        String lastSeen();

        @Override
        void close();
    }

    void publish(String channel, String text);

    /** Listen from after {@code lastSeen} (null: from now on). */
    Listener listen(String channel, String lastSeen, Consumer<Message> onMessage);
}
