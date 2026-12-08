package com.engineeringwithspringboot.realtimeupdates.delivery;

import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import com.engineeringwithspringboot.realtimeupdates.messages.MessageStore;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Sends one client a room's messages exactly once and in seq order, whatever order (or however
 * incompletely) the fan-out delivers them. The next message must have seq = last + 1. Anything
 * else is a gap or a reorder, and the gap is read from Postgres instead.
 *
 * <p>Use it as "subscribe first, then {@link #catchUp()}": a message that commits while we read
 * the backlog is then either in the backlog or arrives as a push, and duplicates are dropped.
 * The other order (read, then subscribe) loses whatever commits in between.
 */
public final class SeqCursor {

    private final long roomId;
    private final MessageStore store;
    private final Consumer<Message> send;
    private final ReentrantLock lock = new ReentrantLock();
    private long last;

    public SeqCursor(long roomId, long after, MessageStore store, Consumer<Message> send) {
        this.roomId = roomId;
        this.last = after;
        this.store = store;
        this.send = send;
    }

    /** Sends everything committed after the cursor. */
    public void catchUp() {
        lock.lock();
        try {
            for (var message : store.afterSeq(roomId, last)) {
                send.accept(message);
                last = message.seq();
            }
        } finally {
            lock.unlock();
        }
    }

    /** A pushed message: send it if it is the next one, drop it if already sent, fill a gap otherwise. */
    public void offer(Message message) {
        lock.lock();
        try {
            if (message.seq() <= last) return;
            if (message.seq() == last + 1) {
                send.accept(message);
                last = message.seq();
            } else {
                catchUp();
            }
        } finally {
            lock.unlock();
        }
    }
}
