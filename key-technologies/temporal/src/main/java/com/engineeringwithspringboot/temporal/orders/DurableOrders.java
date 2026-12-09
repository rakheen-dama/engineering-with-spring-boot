package com.engineeringwithspringboot.temporal.orders;

import com.engineeringwithspringboot.temporal.WorkerSpec;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.worker.Worker;
import org.springframework.stereotype.Component;

/** Episode 1: an order is a workflow, and its id is the workflow id. */
@Component("workflow")
public class DurableOrders implements WorkerSpec {

    public static final String QUEUE = "orders";

    private final WorkflowClient client;
    private final OrderActivitiesImpl activities;

    DurableOrders(WorkflowClient client, OrderActivitiesImpl activities) {
        this.client = client;
        this.activities = activities;
    }

    @Override
    public String taskQueue() {
        return QUEUE;
    }

    @Override
    public void register(Worker worker) {
        worker.registerWorkflowImplementationTypes(OrderWorkflowImpl.class);
        worker.registerActivitiesImplementations(activities);
    }

    /** Starts the workflow and returns at once: the order carries on without this request. */
    public String place(OrderRequest order) {
        var workflowId = "order-" + order.orderId();
        var workflow = client.newWorkflowStub(OrderWorkflow.class, WorkflowOptions.newBuilder()
                .setWorkflowId(workflowId).setTaskQueue(QUEUE).build());
        WorkflowClient.start(workflow::place, order);
        return workflowId;
    }
}
