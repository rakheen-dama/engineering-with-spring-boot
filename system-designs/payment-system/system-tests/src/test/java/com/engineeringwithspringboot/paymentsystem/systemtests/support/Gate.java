package com.engineeringwithspringboot.paymentsystem.systemtests.support;

import com.engineeringwithspringboot.paymentsystem.payments.charge.ChargeHooks;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Episode 4's seam in payment-service: when armed, holds each charge request right after it has read the intent,
 * until {@code parties} requests have read it; then all go on together. That is the interleaving a double click (or
 * a retry sent while the first request still runs) can produce by chance, constructed every time.
 */
public final class Gate implements ChargeHooks {

    private final AtomicReference<CyclicBarrier> barrier = new AtomicReference<>();

    public void arm(int parties) {
        barrier.set(new CyclicBarrier(parties, () -> barrier.set(null)));
    }

    @Override
    public void afterIntentRead(String paymentIntentId) {
        var armed = barrier.get();
        if (armed == null) {
            return;
        }
        try {
            armed.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (BrokenBarrierException | TimeoutException e) {
            barrier.set(null);           // the others never came: let this one go on alone
        }
    }
}
