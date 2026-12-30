package com.engineeringwithspringboot.jobscheduler.worker.effects;

/** Why a run didn't work, in words that its user may read. Any other exception stays in the worker's log. */
public final class TaskFailed extends RuntimeException {

    public TaskFailed(String message) {
        super(message);
    }

    TaskFailed(String message, Throwable cause) {
        super(message, cause);
    }
}
