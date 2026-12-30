package com.engineeringwithspringboot.jobscheduler.worker;

import com.engineeringwithspringboot.jobscheduler.worker.run.RunMessage;

/** Where the system tests let a worker die: they throw an {@link Error}, after which it reports nothing. */
public interface WorkerHooks {

    default void beforeCall(RunMessage run, int attempt) {
    }

    /** The outside world has done its part, and nobody here has written that down yet. */
    default void afterCall(RunMessage run, int attempt) {
    }
}
