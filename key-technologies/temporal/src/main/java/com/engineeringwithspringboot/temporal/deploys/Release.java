package com.engineeringwithspringboot.temporal.deploys;

import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.worker.WorkerFactory;
import io.temporal.worker.WorkerOptions;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * One service's task queue and the worker processes serving it, from its first release to its
 * next. Each worker process is a {@link WorkerFactory} of its own, as it would be a pod of its own.
 */
public abstract class Release implements AutoCloseable {

    protected final WorkflowClient client;
    protected final FulfilmentActivitiesImpl activities;
    protected final String name;
    private final List<WorkerFactory> processes = new ArrayList<>();

    Release(WorkflowClient client, FulfilmentActivitiesImpl activities, String name) {
        this.client = client;
        this.activities = activities;
        this.name = name;
    }

    public String taskQueue() {
        return "release-" + name;
    }

    /** Puts release 1 into service. */
    public abstract void launch();

    /** Ships release 2. */
    public abstract void deploy();

    public String startOrder(String orderId) {
        var workflow = client.newWorkflowStub(Fulfilment.class, WorkflowOptions.newBuilder()
                .setWorkflowId(workflowId(orderId)).setTaskQueue(taskQueue()).build());
        WorkflowClient.start(workflow::ship, orderId);
        return workflowId(orderId);
    }

    public void dispatched(String orderId) {
        client.newWorkflowStub(Fulfilment.class, workflowId(orderId)).dispatched();
    }

    public String workflowId(String orderId) {
        return taskQueue() + "-" + orderId;
    }

    /** Starts a worker process running one release's code. */
    protected WorkerFactory startProcess(Class<? extends Fulfilment> code, WorkerOptions options) {
        var process = WorkerFactory.newInstance(client);
        var worker = process.newWorker(taskQueue(), options);
        worker.registerWorkflowImplementationTypes(code);
        worker.registerActivitiesImplementations(activities);
        process.start();
        processes.add(process);
        return process;
    }

    protected void stopProcess(WorkerFactory process) {
        process.shutdownNow();
        process.awaitTermination(10, TimeUnit.SECONDS);
        processes.remove(process);
    }

    @Override
    public void close() {
        for (var process : List.copyOf(processes)) stopProcess(process);
    }
}
