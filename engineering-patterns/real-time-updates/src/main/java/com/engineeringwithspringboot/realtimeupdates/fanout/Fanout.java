package com.engineeringwithspringboot.realtimeupdates.fanout;

import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import java.net.URI;
import java.util.Optional;

/**
 * Hop 2: how a committed message reaches the server that holds a client's connection.
 * One implementation per instance, chosen by {@code realtime.fanout}.
 */
public interface Fanout {

    /** Called once a message has committed. */
    void publish(Message message);

    /** Hear about a room's new messages on this instance until the subscription is closed. */
    Subscription subscribe(long roomId, Listener listener);

    /** Episode 7: if another instance owns this room, where to send the client instead. */
    default Optional<URI> ownerElsewhere(long roomId) {
        return Optional.empty();
    }

    interface Listener {
        void onMessage(Message message);

        /** This instance is letting go of the connection (shutdown, or the room moved away). */
        default void onEvicted() {
        }
    }

    interface Subscription extends AutoCloseable {
        @Override
        void close();
    }
}
