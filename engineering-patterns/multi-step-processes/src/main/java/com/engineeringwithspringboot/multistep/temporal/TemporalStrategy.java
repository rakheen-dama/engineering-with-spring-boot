package com.engineeringwithspringboot.multistep.temporal;

import com.engineeringwithspringboot.multistep.MultiStepProperties;
import com.engineeringwithspringboot.multistep.order.FulfillmentStrategy;
import com.engineeringwithspringboot.multistep.order.OrderStore;
import com.engineeringwithspringboot.multistep.order.Recoverable;
import io.temporal.client.WorkflowExecutionAlreadyStarted;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import org.springframework.stereotype.Component;

/**
 * Episode 7: hand the order to Temporal and return. No lease, no poller, no
 * outbox: the engine keeps the progress and resumes it on any worker.
 *
 * <p>One gap the engine can't close: saving the order and starting its workflow are
 * two systems. The order's lease covers that hand-off; if we die in between, the
 * recovery poller starts the workflow. Starting it twice is harmless: the workflow
 * id is the order id, and Temporal refuses a second run with the same id.
 */
@Component("temporal")
public class TemporalStrategy implements FulfillmentStrategy, Recoverable {

    private final WorkflowClient client;
    private final OrderStore store;
    private final MultiStepProperties properties;

    public TemporalStrategy(WorkflowClient client, OrderStore store, MultiStepProperties properties) {
        this.client = client;
        this.store = store;
        this.properties = properties;
    }

    @Override
    public void start(long orderId) {
        start(orderId, properties.pickDeadline());
    }

    /** As {@link #start(long)}, with the pick deadline given: the workflow takes it as input, not from config. */
    public void start(long orderId, java.time.Duration pickDeadline) {
        var order = store.get(orderId);
        var workflow = client.newWorkflowStub(OrderWorkflow.class, WorkflowOptions.newBuilder()
                .setTaskQueue(properties.temporal().taskQueue())
                .setWorkflowId(workflowId(orderId))          // one workflow per order, so a retried start can't run it twice
                .build());
        try {
            WorkflowClient.start(workflow::fulfil,
                    new FulfilmentInput(orderId, order.pickRequired(), pickDeadline.toMillis()));
        } catch (WorkflowExecutionAlreadyStarted startedBefore) {
            // An earlier attempt got as far as Temporal. Nothing left but to record the hand-off.
        }
        store.handedOff(orderId);
    }

    /** Only reached if the hand-off never got recorded. */
    @Override
    public void resume(long orderId) {
        start(orderId);
    }

    @Override
    public boolean waitsForPick() {
        return true;
    }

    @Override
    public void picked(long orderId) {
        try {
            client.newWorkflowStub(OrderWorkflow.class, workflowId(orderId)).picked();
        } catch (WorkflowNotFoundException alreadyFinished) {
            // The deadline passed and the order was cancelled. A late pick changes nothing.
        }
    }

    private static String workflowId(long orderId) {
        return "order-" + orderId;
    }
}
