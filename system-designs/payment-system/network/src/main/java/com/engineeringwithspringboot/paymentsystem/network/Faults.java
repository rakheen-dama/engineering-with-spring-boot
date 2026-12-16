package com.engineeringwithspringboot.paymentsystem.network;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Faults for the next authorizations, in order, switched on through the admin API:
 * <ul>
 *   <li>{@code LOST_RESPONSE}: the issuer approves (or declines) and the network records it, but the answer never
 *       reaches the caller in time (episode 7).</li>
 *   <li>{@code LOST_REQUEST}: the request never reaches the issuer; nothing is recorded, the caller times out.</li>
 *   <li>{@code HOLD}: the authorization waits until released, then completes normally (episode 5: a slow network).</li>
 * </ul>
 * And standing {@link Conditions} for the measurements: a latency added to every authorization, and a share of
 * responses lost at random.
 */
@Component
public class Faults {

    public enum Mode { LOST_RESPONSE, LOST_REQUEST, HOLD }

    private final ConcurrentLinkedQueue<Mode> next = new ConcurrentLinkedQueue<>();
    /** Holds wait on the current gate; release() opens it and puts a new one in place for later holds. */
    private final java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CountDownLatch> gate =
            new java.util.concurrent.atomic.AtomicReference<>(new java.util.concurrent.CountDownLatch(1));
    private final AtomicInteger held = new AtomicInteger();
    private final java.util.concurrent.atomic.AtomicReference<Conditions> conditions =
            new java.util.concurrent.atomic.AtomicReference<>(new Conditions(0, 0));

    /** @param latencyMillis added to every authorization; @param lostResponseRate share of answers lost (0 to 1) */
    public record Conditions(long latencyMillis, double lostResponseRate) {
    }

    public void conditions(Conditions next) {
        conditions.set(next);
    }

    public Conditions conditions() {
        return conditions.get();
    }

    public void add(Mode mode, int count) {
        for (int i = 0; i < count; i++) {
            next.add(mode);
        }
    }

    /** The fault for the authorization arriving now: the next one switched on, else a random loss, else null. */
    Mode take() {
        var fault = next.poll();
        if (fault == null && java.util.concurrent.ThreadLocalRandom.current().nextDouble() < conditions.get().lostResponseRate()) {
            return Mode.LOST_RESPONSE;
        }
        return fault;
    }

    void hold(java.time.Duration max) throws InterruptedException {
        var current = gate.get();
        held.incrementAndGet();
        try {
            current.await(max.toMillis(), TimeUnit.MILLISECONDS);
        } finally {
            held.decrementAndGet();
        }
    }

    public int held() {
        return held.get();
    }

    /** Lets every held authorization go on, and clears faults not yet used. */
    public void release() {
        next.clear();
        gate.getAndSet(new java.util.concurrent.CountDownLatch(1)).countDown();
    }
}
