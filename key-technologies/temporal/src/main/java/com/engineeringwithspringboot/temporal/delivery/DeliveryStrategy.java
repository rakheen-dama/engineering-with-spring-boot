package com.engineeringwithspringboot.temporal.delivery;

import com.engineeringwithspringboot.temporal.WorkerSpec;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.worker.Worker;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** One implementation of {@link DeliveryWorkflow} on its own task queue. */
public abstract class DeliveryStrategy implements WorkerSpec {

    protected final WorkflowClient client;
    private final JdbcClient jdbc;
    private final DeliveryActivitiesImpl activities;
    private final String key;
    private final Class<? extends DeliveryWorkflow> implementation;

    DeliveryStrategy(WorkflowClient client, JdbcClient jdbc, DeliveryActivitiesImpl activities, String key,
                     Class<? extends DeliveryWorkflow> implementation) {
        this.client = client;
        this.jdbc = jdbc;
        this.activities = activities;
        this.key = key;
        this.implementation = implementation;
    }

    @Override
    public String taskQueue() {
        return key;
    }

    @Override
    public void register(Worker worker) {
        worker.registerWorkflowImplementationTypes(implementation);
        worker.registerActivitiesImplementations(activities);
    }

    public String track(String orderId) {
        var workflow = client.newWorkflowStub(DeliveryWorkflow.class, WorkflowOptions.newBuilder()
                .setWorkflowId(workflowId(orderId)).setTaskQueue(key).build());
        WorkflowClient.start(workflow::track, orderId);
        return workflowId(orderId);
    }

    /** The carrier's webhook: the carrier records the delivery, and we may pass it on. */
    public void carrierDelivered(String orderId) {
        jdbc.sql("INSERT INTO carrier_deliveries (order_id) VALUES (?) ON CONFLICT DO NOTHING").param(orderId).update();
        notifyWorkflow(orderId);
    }

    protected abstract void notifyWorkflow(String orderId);

    public String status(String orderId) {
        return client.newWorkflowStub(DeliveryWorkflow.class, workflowId(orderId)).status();
    }

    public String workflowId(String orderId) {
        return key + "-" + orderId;
    }

    @Component("poll-carrier")
    static class Poll extends DeliveryStrategy {
        Poll(WorkflowClient client, JdbcClient jdbc, DeliveryActivitiesImpl activities) {
            super(client, jdbc, activities, "poll-carrier", PollingDelivery.class);
        }

        @Override
        protected void notifyWorkflow(String orderId) {
            // nothing: the workflow polls the carrier
        }
    }

    @Component("signal")
    static class Signal extends DeliveryStrategy {
        Signal(WorkflowClient client, JdbcClient jdbc, DeliveryActivitiesImpl activities) {
            super(client, jdbc, activities, "signal", SignalledDelivery.class);
        }

        @Override
        protected void notifyWorkflow(String orderId) {
            client.newWorkflowStub(DeliveryWorkflow.class, workflowId(orderId)).delivered();
        }
    }
}
