package com.engineeringwithspringboot.datamodeling.support;

import com.engineeringwithspringboot.datamodeling.race.WriteGate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Test-only gate: once armed for an operation, every write of it waits just before writing until the test opens
 * the gate (at most 10 s). The test learns that callers are waiting from {@link Hold#arrived()}.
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
            h.release().await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
