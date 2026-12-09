package com.engineeringwithspringboot.temporal.payments;

import com.engineeringwithspringboot.temporal.WorkerSpec;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.worker.Worker;
import org.springframework.stereotype.Component;

/** The same workflow on two task queues, each served with a different {@link Charge} implementation. */
public class ChargeStrategy implements WorkerSpec {

    private final WorkflowClient client;
    private final String key;
    private final Charge charge;

    ChargeStrategy(WorkflowClient client, String key, Charge charge) {
        this.client = client;
        this.key = key;
        this.charge = charge;
    }

    @Override
    public String taskQueue() {
        return key;
    }

    @Override
    public void register(Worker worker) {
        worker.registerWorkflowImplementationTypes(PaymentWorkflowImpl.class);
        worker.registerActivitiesImplementations(charge);
    }

    /** Starts the payment and returns its workflow id. */
    public String pay(String orderId, long amountCents) {
        var workflowId = key + "-" + orderId;
        var workflow = client.newWorkflowStub(PaymentWorkflow.class, WorkflowOptions.newBuilder()
                .setWorkflowId(workflowId).setTaskQueue(key).build());
        WorkflowClient.start(workflow::pay, orderId, amountCents);
        return workflowId;
    }

    @Component("charge-naive")
    static class Naive extends ChargeStrategy {
        Naive(WorkflowClient client, NaiveCharge charge) {
            super(client, "charge-naive", charge);
        }
    }

    @Component("charge-idempotent")
    static class Idempotent extends ChargeStrategy {
        Idempotent(WorkflowClient client, IdempotentCharge charge) {
            super(client, "charge-idempotent", charge);
        }
    }
}
