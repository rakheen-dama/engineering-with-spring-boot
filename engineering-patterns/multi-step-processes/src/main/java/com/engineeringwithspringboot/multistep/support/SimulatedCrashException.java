package com.engineeringwithspringboot.multistep.support;

/**
 * Stands in for the process dying. Whatever the strategy held in memory is gone;
 * only what it already wrote down (or told someone else) survives.
 */
public class SimulatedCrashException extends RuntimeException {

    public SimulatedCrashException(long orderId, Action action, FailureInjector.Moment moment) {
        super("Simulated crash: order %d, %s, %s".formatted(orderId, action, moment));
    }
}
