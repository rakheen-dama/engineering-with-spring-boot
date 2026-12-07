package com.engineeringwithspringboot.realtimeupdates.fanout;

import com.engineeringwithspringboot.realtimeupdates.fanout.Fanout.Listener;
import com.engineeringwithspringboot.realtimeupdates.fanout.Fanout.Subscription;
import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * The connections this instance holds, by room. Every fan-out ends here: it is the "look up which
 * connection belongs to this room" step of the lesson.
 *
 * <p>Each listener is called on its own virtual thread, so a writer never waits for a thousand
 * slow sockets. The price: two messages can reach one listener in either order. Push strategies
 * put them back in order with a {@code SeqCursor}.
 */
@Component
public class LocalSubscribers {

    private static final Logger log = LoggerFactory.getLogger(LocalSubscribers.class);

    private final ConcurrentMap<Long, Set<Listener>> byRoom = new ConcurrentHashMap<>();
    private final ExecutorService sends = Executors.newVirtualThreadPerTaskExecutor();
    private volatile boolean draining;

    public Subscription add(long roomId, Listener listener) {
        // One atomic step: a concurrent remove() of the room's last listener can't drop the set
        // between finding it and adding to it (the new listener would never hear anything).
        byRoom.compute(roomId, (_, listeners) -> {
            var set = listeners != null ? listeners : ConcurrentHashMap.<Listener>newKeySet();
            set.add(listener);
            return set;
        });
        return () -> remove(roomId, listener);
    }

    /** Returns true if that was the room's last listener here. */
    public boolean remove(long roomId, Listener listener) {
        var emptied = new boolean[1];
        byRoom.computeIfPresent(roomId, (_, listeners) -> {
            listeners.remove(listener);
            emptied[0] = listeners.isEmpty();
            return emptied[0] ? null : listeners;
        });
        return emptied[0];
    }

    public void dispatch(Message message) {
        for (var listener : byRoom.getOrDefault(message.roomId(), Set.of())) {
            sends.execute(() -> {
                try {
                    listener.onMessage(message);
                } catch (RuntimeException e) {
                    log.debug("dropping a listener of room {}: {}", message.roomId(), e.toString());
                    remove(message.roomId(), listener);
                }
            });
        }
    }

    public int count(long roomId) {
        return byRoom.getOrDefault(roomId, Set.of()).size();
    }

    public Set<Long> rooms() {
        return Set.copyOf(byRoom.keySet());
    }

    /** Lets go of every connection to a room. The clients reconnect, and resume from their cursor. */
    public void evict(long roomId) {
        var listeners = byRoom.remove(roomId);
        if (listeners != null) listeners.forEach(Listener::onEvicted);
    }

    /**
     * Deployments: on shutdown, refuse new connections and end every open one now, instead of
     * letting graceful shutdown wait for them. Clients reconnect to another instance and resume
     * from their cursor.
     */
    @EventListener(ContextClosedEvent.class)
    void evictAll() {
        draining = true;
        rooms().forEach(this::evict);
    }

    /** Shutting down: new streams and sockets should go to another instance. */
    public boolean draining() {
        return draining;
    }
}
