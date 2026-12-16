package com.engineeringwithspringboot.paymentsystem.systemtests.support;

import com.engineeringwithspringboot.paymentsystem.payments.charge.ChargeHooks;
import com.engineeringwithspringboot.paymentsystem.payments.charge.Outcome;
import com.engineeringwithspringboot.paymentsystem.payments.intent.Transaction;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Episode 8's seam in payment-service: the next charge "dies" at one point. Throwing there leaves what a kill -9 at
 * that instant leaves: the pending transaction committed, and nothing after the crash point recorded.
 */
public final class Crash implements ChargeHooks {

    private final AtomicInteger beforeNetwork = new AtomicInteger();
    private final AtomicInteger afterNetwork = new AtomicInteger();

    /** The next charge dies before the network hears of it. */
    public void beforeNetwork() {
        beforeNetwork.set(1);
    }

    /** The next charge dies after the network answered, before the answer is recorded. */
    public void afterNetwork() {
        afterNetwork.set(1);
    }

    @Override
    public void beforeNetwork(Transaction tx) {
        if (beforeNetwork.getAndSet(0) > 0) {
            throw new IllegalStateException("simulated crash before calling the network for " + tx.id());
        }
    }

    @Override
    public void afterNetwork(Transaction tx, Outcome outcome) {
        if (afterNetwork.getAndSet(0) > 0) {
            throw new IllegalStateException("simulated crash after the network answered " + tx.id());
        }
    }
}
