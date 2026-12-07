package com.engineeringwithspringboot.longrunningtasks.queue;

/** Episode 3: how the queue finds out that a worker holding a job has died. */
public enum Liveness {
    /** It doesn't. A job held by a dead worker is held forever. */
    NONE,
    /** One lease, set when the job is taken. A job that runs longer than the lease is handed out again. */
    FIXED_LEASE,
    /** A short lease that the worker keeps pushing forward while it is alive. */
    HEARTBEAT
}
