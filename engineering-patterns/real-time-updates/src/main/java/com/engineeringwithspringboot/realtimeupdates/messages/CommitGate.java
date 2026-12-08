package com.engineeringwithspringboot.realtimeupdates.messages;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * An explicit, documented demo knob (see CLAUDE.md): lets a test hold one writer's transaction
 * open after its insert, just before it commits. That is how episode 1 makes two messages commit
 * in the opposite order to their ids, on demand. Does nothing unless a test arms it.
 */
@Component
public class CommitGate {

    public record Hold(CountDownLatch reached, CountDownLatch released) {

        public void awaitReached() throws InterruptedException {
            if (!reached.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("the writer never got there");
        }

        public void release() {
            released.countDown();
        }
    }

    private final ConcurrentMap<String, Hold> holds = new ConcurrentHashMap<>();

    /** The next writer of a message with this body stops before committing until released. */
    public Hold holdBeforeCommit(String body) {
        var hold = new Hold(new CountDownLatch(1), new CountDownLatch(1));
        holds.put(body, hold);
        return hold;
    }

    void beforeCommit(NewMessage message) {
        var hold = holds.remove(message.body());
        if (hold == null) return;
        hold.reached().countDown();
        try {
            hold.released().await(Duration.ofSeconds(30).toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
