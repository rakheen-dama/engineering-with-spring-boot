package com.engineeringwithspringboot.temporal.promise;

import com.engineeringwithspringboot.temporal.WorkerSpec;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.worker.Worker;

/** Runs one implementation of {@link DeliveryPromiseWorkflow} on a task queue named after the strategy. */
public abstract class PromiseStrategy implements WorkerSpec {

    private final WorkflowClient client;
    private final PromiseActivitiesImpl activities;
    private final String key;
    private final Class<? extends DeliveryPromiseWorkflow> implementation;

    PromiseStrategy(WorkflowClient client, PromiseActivitiesImpl activities, String key,
                    Class<? extends DeliveryPromiseWorkflow> implementation) {
        this.client = client;
        this.activities = activities;
        this.key = key;
        this.implementation = implementation;
    }

    @Override
    public String taskQueue() {
        return "promise-" + key;
    }

    @Override
    public void register(Worker worker) {
        worker.registerWorkflowImplementationTypes(implementation);
        worker.registerActivitiesImplementations(activities);
    }

    public String start(String orderId) {
        var workflowId = "promise-" + key + "-" + orderId;
        var workflow = client.newWorkflowStub(DeliveryPromiseWorkflow.class, WorkflowOptions.newBuilder()
                .setWorkflowId(workflowId).setTaskQueue(taskQueue()).build());
        WorkflowClient.start(workflow::fulfil, orderId);
        return workflowId;
    }

    public Class<? extends DeliveryPromiseWorkflow> implementation() {
        return implementation;
    }
}
