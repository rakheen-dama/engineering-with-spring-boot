package com.engineeringwithspringboot.temporal;

import io.temporal.client.WorkflowClient;
import io.temporal.worker.WorkerFactory;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * The worker process: polls every task queue in {@link WorkerSpec} and runs our workflow and
 * activity code. Temporal never runs our code itself. {@link #restart()} is what a deploy or a
 * crash looks like to a running workflow: its cached state is gone, and the next workflow task
 * is replayed from the event history.
 */
@Component
public class Workers implements SmartLifecycle {

    private final WorkflowClient client;
    private final List<WorkerSpec> specs;
    private final boolean enabled;
    private volatile WorkerFactory factory;

    Workers(WorkflowClient client, List<WorkerSpec> specs, TemporalProperties properties) {
        this.client = client;
        this.specs = specs;
        this.enabled = properties.workersEnabled();
    }

    @Override
    public synchronized void start() {
        if (!enabled || factory != null) return;
        var newFactory = WorkerFactory.newInstance(client);
        for (var spec : specs) spec.register(newFactory.newWorker(spec.taskQueue(), spec.options()));
        newFactory.start();
        factory = newFactory;
    }

    @Override
    public synchronized void stop() {
        if (factory == null) return;
        factory.shutdownNow();
        factory.awaitTermination(10, TimeUnit.SECONDS);
        factory = null;
    }

    /** Kill the worker process and start a fresh one: same code, empty workflow cache. */
    public synchronized void restart() {
        stop();
        start();
    }

    @Override
    public boolean isRunning() {
        return factory != null;
    }
}
