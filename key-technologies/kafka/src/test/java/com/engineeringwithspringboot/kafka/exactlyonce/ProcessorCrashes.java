package com.engineeringwithspringboot.kafka.exactlyonce;

import org.springframework.boot.test.context.TestComponent;

import java.util.concurrent.atomic.AtomicInteger;

/** Test-only {@link CommitHook}: the processor dies before committing its n-th batch, once. */
@TestComponent
public class ProcessorCrashes implements CommitHook {

    public static class SimulatedCrash extends RuntimeException {
        SimulatedCrash(int batch) {
            super("simulated crash before committing batch #" + batch);
        }
    }

    private final AtomicInteger countdown = new AtomicInteger(-1);
    private volatile int nth;

    public void crashBeforeCommitting(int nthBatch) {
        nth = nthBatch;
        countdown.set(nthBatch);
    }

    public void reset() {
        countdown.set(-1);
    }

    @Override
    public void beforeCommit() {
        if (countdown.get() > 0 && countdown.decrementAndGet() == 0) throw new SimulatedCrash(nth);
    }
}
