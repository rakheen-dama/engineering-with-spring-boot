package com.engineeringwithspringboot.dynamodb;

/** Thrown by {@link Faults} where a test wants the process to die. */
public class SimulatedCrash extends RuntimeException {

    public SimulatedCrash(String where) {
        super("simulated crash: " + where);
    }
}
