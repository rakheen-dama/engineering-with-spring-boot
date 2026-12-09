package com.engineeringwithspringboot.kafka.commits;

import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import org.springframework.boot.test.context.TestComponent;

import java.util.concurrent.atomic.AtomicInteger;

/** Test-only {@link ApplyHook}: the consumer dies just before applying its n-th scan, once. */
@TestComponent
public class Crashes implements ApplyHook {

    public static class SimulatedCrash extends RuntimeException {
        SimulatedCrash(int n) {
            super("simulated crash before applying scan #" + n);
        }
    }

    private final AtomicInteger countdown = new AtomicInteger(-1);
    private volatile int nth;

    public void crashBeforeApplying(int nth) {
        this.nth = nth;
        countdown.set(nth);
    }

    public void reset() {
        countdown.set(-1);
    }

    @Override
    public void beforeApply(ParcelScan scan) {
        if (countdown.get() > 0 && countdown.decrementAndGet() == 0) throw new SimulatedCrash(nth);
    }
}
