package com.engineeringwithspringboot.datamodeling.support;

import com.engineeringwithspringboot.datamodeling.race.WriteGate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Test-only gate: once armed for an operation, every write of it waits just before writing until the test opens
 * the gate. The test learns that callers are waiting from {@link Hold#arrived()}. A gate still shut after 10 s fails
 * the write instead of letting it through: a write that went ahead on its own would mean the race never happened.
 */
public class HeldGate implements WriteGate {

    public record Hold(String operation, CountDownLatch arrived, CountDownLatch release) {

        /** Waits until {@code parties} callers are held at the gate. */
        public void awaitArrivals() throws InterruptedException {
            if (!arrived.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException(arrived.getCount() + " callers never reached the '" + operation + "' gate");
            }
        }

        public void open() {
            release.countDown();
        }
    }

    private volatile Hold hold;

    public Hold hold(String operation, int parties) {
        var h = new Hold(operation, new CountDownLatch(parties), new CountDownLatch(1));
        hold = h;
        return h;
    }

    public void disarm() {
        var h = hold;
        hold = null;
        if (h != null) h.open();
    }

    @Override
    public void beforeWrite(String operation) {
        var h = hold;
        if (h == null || !h.operation().equals(operation)) return;
        h.arrived().countDown();
        try {
            if (!h.release().await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the '" + operation + "' gate was never opened");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted at the '" + operation + "' gate", e);
        }
    }
}
