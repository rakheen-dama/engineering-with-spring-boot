package com.engineeringwithspringboot.multistep.dbos;

import com.engineeringwithspringboot.multistep.order.OrderStatus;
import dev.dbos.transact.DBOS;
import dev.dbos.transact.workflow.StepOptions;
import dev.dbos.transact.workflow.Workflow;
import dev.dbos.transact.workflow.WorkflowClassName;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Supplier;

/**
 * Episode 10: the order as a DBOS workflow. Same shape as episode 7's Temporal workflow,
 * but there is no workflow server: every step's result is written to the {@code dbos}
 * schema in our own Postgres. After a crash, the restarted process runs this method
 * again from the top; each step that already has a saved result returns it instead of
 * running. Same rule as Temporal: workflow code must be deterministic, and everything
 * that touches the outside world is a step.
 *
 * <p>Differences you write yourself here: retries (DBOS's default is a single attempt)
 * and the undo list (there is no Saga helper).
 */
@WorkflowClassName("DbosOrderWorkflow")
public class DbosOrderWorkflowImpl implements DbosOrderWorkflow {

    private final DBOS dbos;
    private final DbosOrderSteps steps;

    public DbosOrderWorkflowImpl(DBOS dbos, DbosOrderSteps steps) {
        this.dbos = dbos;
        this.steps = steps;
    }

    @Override
    @Workflow(name = "fulfil")
    public OrderStatus fulfil(long orderId, boolean pickRequired, long pickDeadlineMillis) {
        Deque<Runnable> undo = new ArrayDeque<>();

        if (!forward("charge", () -> steps.charge(orderId))) {
            return compensate(orderId, undo);
        }
        undo.push(() -> back("refund", () -> steps.refund(orderId)));

        // Episode 10's version of episode 8: a step added while orders were in flight.
        if (dbos.patch("fraud-check") && !forward("screenForFraud", () -> steps.screenForFraud(orderId))) {
            return compensate(orderId, undo);
        }

        if (!forward("reserve", () -> steps.reserve(orderId))) {
            return compensate(orderId, undo);
        }
        undo.push(() -> back("release", () -> steps.release(orderId)));

        if (!forward("createLabel", () -> steps.createLabel(orderId))) {
            return compensate(orderId, undo);
        }
        undo.push(() -> back("voidLabel", () -> steps.voidLabel(orderId)));

        if (pickRequired) {
            back("markAwaitingPick", () -> steps.markAwaitingPick(orderId));
            // A durable wait: the deadline is saved, so it still counts from here after a restart.
            if (dbos.<String>recv(PICKED, Duration.ofMillis(pickDeadlineMillis)).isEmpty()) {
                return compensate(orderId, undo);
            }
        }

        forward("sendConfirmation", () -> steps.sendConfirmation(orderId));
        back("finish", () -> steps.finish(orderId, OrderStatus.COMPLETED));
        return OrderStatus.COMPLETED;
    }

    private OrderStatus compensate(long orderId, Deque<Runnable> undo) {
        try {
            while (!undo.isEmpty()) {
                undo.pop().run();                                   // newest first
            }
        } catch (RuntimeException undoKeptFailing) {
            back("finish", () -> steps.finish(orderId, OrderStatus.NEEDS_ATTENTION));
            return OrderStatus.NEEDS_ATTENTION;
        }
        back("finish", () -> steps.finish(orderId, OrderStatus.COMPENSATED));
        return OrderStatus.COMPENSATED;
    }

    /** Forward steps retry until they work: outages end. */
    private boolean forward(String name, Supplier<Boolean> step) {
        return dbos.<Boolean, RuntimeException>runStep(step::get, new StepOptions(name)
                .withMaxAttempts(Integer.MAX_VALUE)
                .withRetryInterval(Duration.ofMillis(200))
                .withBackoffRate(1.0));                             // DBOS has no maximum interval, so no growth
    }

    /** Undo steps get ten tries, then a person looks at the order. */
    private void back(String name, Runnable step) {
        dbos.<RuntimeException>runStep(step::run, new StepOptions(name)
                .withMaxAttempts(10)
                .withRetryInterval(Duration.ofMillis(200))
                .withBackoffRate(1.5));
    }
}
