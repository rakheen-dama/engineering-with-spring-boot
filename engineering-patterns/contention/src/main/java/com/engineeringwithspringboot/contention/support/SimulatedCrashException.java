package com.engineeringwithspringboot.contention.support;

public class SimulatedCrashException extends RuntimeException {

    public SimulatedCrashException(FailurePoint point) {
        super("Simulated crash at " + point);
    }
}
