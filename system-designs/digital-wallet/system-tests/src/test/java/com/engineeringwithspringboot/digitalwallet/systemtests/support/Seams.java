package com.engineeringwithspringboot.digitalwallet.systemtests.support;

import com.engineeringwithspringboot.digitalwallet.funding.FundingHooks;
import com.engineeringwithspringboot.digitalwallet.notification.NotificationHooks;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.WalletHooks;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The services' test seams, in one object handed to wallet-, funding- and notification-service. A point (by name:
 * {@code AFTER_LOCKS}, {@code AFTER_CHARGE_CALL}, {@code BEFORE_STORE}, ...) can be armed with one behaviour:
 * <ul>
 *   <li>a <b>gate</b>: the first {@code parties} requests to reach it wait for each other, then all go on (the
 *       interleaving a race produces by chance, constructed every time). A request that can't get there (blocked on
 *       a lock) leaves the others waiting until the gate's timeout, then they go on alone;
 *   <li>a <b>hold</b>: every request that reaches it waits until the test releases them;
 *   <li>a <b>crash</b>: the next request to reach it throws, leaving what a kill -9 at that instant would leave.
 * </ul>
 * A gate and a crash disarm themselves once used.
 */
public final class Seams implements WalletHooks, FundingHooks, NotificationHooks {

    private sealed interface Behaviour {
    }

    private record Gate(CyclicBarrier barrier, Duration timeout) implements Behaviour {
    }

    private record Crash() implements Behaviour {
    }

    /** Requests held at a point until {@link #release()}. */
    public static final class Hold implements Behaviour {
        private final CountDownLatch released = new CountDownLatch(1);
        private final AtomicInteger held = new AtomicInteger();

        public int held() {
            return held.get();
        }

        public void release() {
            released.countDown();
        }

        void await() {
            held.incrementAndGet();
            try {
                if (!released.await(30, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("held for 30 s and never released");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                held.decrementAndGet();
            }
        }
    }

    private final Map<String, Behaviour> armed = new ConcurrentHashMap<>();

    public void gate(String point, int parties, Duration timeout) {
        armed.put(point, new Gate(new CyclicBarrier(parties), timeout));
    }

    public Hold hold(String point) {
        var hold = new Hold();
        armed.put(point, hold);
        return hold;
    }

    /** Disarms the point and lets everything held there go. */
    public void release(String point) {
        if (armed.remove(point) instanceof Hold hold) {
            hold.release();
        }
    }

    public void crash(String point) {
        armed.put(point, new Crash());
    }

    public void disarm(String point) {
        armed.remove(point);
    }

    @Override
    public void at(WalletHooks.Point point, UUID transactionId) {
        at(point.name());
    }

    @Override
    public void at(FundingHooks.Point point, UUID id) {
        at(point.name());
    }

    @Override
    public void beforeStore(UUID transactionId) {
        at("BEFORE_STORE");
    }

    private void at(String point) {
        switch (armed.get(point)) {
            case null -> { }
            case Gate gate -> {
                try {
                    gate.barrier().await(gate.timeout().toMillis(), TimeUnit.MILLISECONDS);
                    armed.remove(point, gate);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (BrokenBarrierException | TimeoutException e) {
                    armed.remove(point, gate);           // the others never came: go on alone
                }
            }
            case Hold hold -> hold.await();
            case Crash crash -> {
                if (armed.remove(point, crash)) {
                    throw new IllegalStateException("simulated crash at " + point);
                }
            }
        }
    }
}
