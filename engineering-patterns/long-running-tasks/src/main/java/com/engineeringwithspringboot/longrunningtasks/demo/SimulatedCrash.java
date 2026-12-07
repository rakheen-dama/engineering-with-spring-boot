package com.engineeringwithspringboot.longrunningtasks.demo;

/**
 * "The process died here." An {@link Error}, so no {@code catch (RuntimeException)} on the way
 * up mistakes it for an ordinary failure: nothing gets acknowledged, nothing gets cleaned up.
 * Only {@code finally} blocks run, and the only one on that path stops the dead worker's
 * heartbeat, which a real crash would stop too.
 */
public class SimulatedCrash extends Error {

    public SimulatedCrash(String where) {
        super("simulated crash: " + where, null, false, false);
    }
}
