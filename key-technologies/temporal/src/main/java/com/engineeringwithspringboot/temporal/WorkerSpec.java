package com.engineeringwithspringboot.temporal;

import io.temporal.worker.Worker;
import io.temporal.worker.WorkerOptions;

/**
 * One task queue and what our worker serves on it. Every strategy gets its own queue, so two
 * implementations of the same workflow interface can run side by side.
 */
public interface WorkerSpec {

    String taskQueue();

    void register(Worker worker);

    default WorkerOptions options() {
        return WorkerOptions.getDefaultInstance();
    }
}
