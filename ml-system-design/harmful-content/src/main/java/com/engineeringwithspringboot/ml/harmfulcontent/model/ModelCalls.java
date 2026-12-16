package com.engineeringwithspringboot.ml.harmfulcontent.model;

import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/** How often each model ran since start (or the last reset): episode 11b counts encoder runs. */
@Component
public class ModelCalls {

    private final AtomicLong encoder = new AtomicLong();

    void encoder() {
        encoder.incrementAndGet();
    }

    public long encoderRuns() {
        return encoder.get();
    }

    public void reset() {
        encoder.set(0);
    }
}
