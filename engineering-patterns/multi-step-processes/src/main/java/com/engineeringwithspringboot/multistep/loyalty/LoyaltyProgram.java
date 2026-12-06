package com.engineeringwithspringboot.multistep.loyalty;

import com.engineeringwithspringboot.multistep.MultiStepProperties;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import org.springframework.stereotype.Component;

/**
 * Tells a customer's loyalty workflow about a completed order, starting the workflow
 * if this is the customer's first order ({@code signalWithStart}). The workflow id is
 * the customer id, so there is exactly one per customer however many runs it goes through.
 */
@Component
public class LoyaltyProgram {

    private final WorkflowClient client;
    private final String taskQueue;

    public LoyaltyProgram(WorkflowClient client, MultiStepProperties properties) {
        this.client = client;
        this.taskQueue = properties.temporal().taskQueue();
    }

    public void orderCompleted(String customerId, long orderId, long amountCents) {
        var stub = client.newUntypedWorkflowStub("LoyaltyWorkflow", WorkflowOptions.newBuilder()
                .setTaskQueue(taskQueue)
                .setWorkflowId(workflowId(customerId))
                .build());
        stub.signalWithStart("orderCompleted",
                new Object[] {orderId, amountCents},
                new Object[] {LoyaltyState.newMember(customerId)});
    }

    public static String workflowId(String customerId) {
        return "loyalty-" + customerId;
    }
}
