package com.engineeringwithspringboot.showcase.paymentsystem.network.demo;

import com.engineeringwithspringboot.showcase.paymentsystem.network.NetworkProperties;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * What goes wrong with the next authorizations, in order; each fault is used up by one of them. Kept in memory: a
 * restart of the stand-in clears them.
 */
@Component
public class Faults {

    public enum Kind {
        /** Decided and recorded; the answer comes long after everyone stopped waiting. */
        LOSE_ANSWER,
        /** Never arrives: nothing is recorded, and the caller waits in vain. */
        LOSE_REQUEST,
        /** Decided, and answered after a delay the caller still waits for. */
        SLOW_ANSWER
    }

    /** @param delay of a slow answer, else null */
    public record Fault(Kind kind, Duration delay) {
    }

    private final ConcurrentLinkedQueue<Fault> waiting = new ConcurrentLinkedQueue<>();
    private final AtomicInteger holding = new AtomicInteger();
    private final Duration lostAnswerHold;

    Faults(NetworkProperties properties) {
        this.lostAnswerHold = properties.lostAnswerHold();
    }

    void add(Fault fault, int count) {
        for (int i = 0; i < count; i++) {
            waiting.add(fault);
        }
    }

    /** The fault of the authorization arriving now, or null. */
    public Fault next() {
        return waiting.poll();
    }

    void clear() {
        waiting.clear();
    }

    List<Fault> waiting() {
        return List.copyOf(waiting);
    }

    int holding() {
        return holding.get();
    }

    /** Keeps the caller waiting as {@code fault} says. Nothing else is held meanwhile, no database connection either. */
    public void hold(Fault fault) throws InterruptedException {
        holding.incrementAndGet();
        try {
            Thread.sleep(fault.kind() == Kind.SLOW_ANSWER ? fault.delay() : lostAnswerHold);
        } finally {
            holding.decrementAndGet();
        }
    }
}
