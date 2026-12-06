package com.engineeringwithspringboot.contention.support;

import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

/**
 * An explicit, documented demo knob (see CLAUDE.md): lets a test make the
 * process "crash" at a named point exactly once. Does nothing unless armed.
 */
@Component
public class FailureInjector {

    private final AtomicReference<FailurePoint> armed = new AtomicReference<>();

    public void arm(FailurePoint point) {
        armed.set(point);
    }

    public void disarm() {
        armed.set(null);
    }

    public void maybeCrash(FailurePoint point) {
        if (armed.compareAndSet(point, null)) {
            throw new SimulatedCrashException(point);
        }
    }
}
