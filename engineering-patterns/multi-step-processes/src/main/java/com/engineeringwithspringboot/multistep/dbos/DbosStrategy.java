package com.engineeringwithspringboot.multistep.dbos;

import com.engineeringwithspringboot.multistep.MultiStepProperties;
import com.engineeringwithspringboot.multistep.order.FulfillmentStrategy;
import com.engineeringwithspringboot.multistep.order.OrderStore;
import com.engineeringwithspringboot.multistep.order.Recoverable;
import dev.dbos.transact.StartWorkflowOptions;
import org.springframework.stereotype.Component;

/**
 * Episode 10: durable execution with nothing but Postgres. Like {@code temporal}, it
 * hands the order to the engine and returns; the hand-off is covered by the order's
 * lease, and starting twice is harmless because the workflow id is the order id.
 */
@Component("dbos")
public class DbosStrategy implements FulfillmentStrategy, Recoverable {

    private final DbosRuntime runtime;
    private final OrderStore store;
    private final long pickDeadlineMillis;

    public DbosStrategy(DbosRuntime runtime, OrderStore store, MultiStepProperties properties) {
        this.runtime = runtime;
        this.store = store;
        this.pickDeadlineMillis = properties.pickDeadline().toMillis();
    }

    @Override
    public void start(long orderId) {
        var order = store.get(orderId);
        var workflow = runtime.workflow();
        runtime.dbos().startWorkflow(
                () -> workflow.fulfil(orderId, order.pickRequired(), pickDeadlineMillis),
                new StartWorkflowOptions(workflowId(orderId)));     // same id again returns the same workflow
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

    /** A durable message to the workflow. It's stored even if the workflow isn't waiting yet. */
    @Override
    public void picked(long orderId) {
        runtime.dbos().send(workflowId(orderId), "picked", DbosOrderWorkflow.PICKED);
    }

    public static String workflowId(long orderId) {
        return "order-" + orderId;
    }
}
