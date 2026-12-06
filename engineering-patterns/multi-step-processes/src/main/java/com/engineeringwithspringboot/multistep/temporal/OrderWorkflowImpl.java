package com.engineeringwithspringboot.multistep.temporal;

import com.engineeringwithspringboot.multistep.order.OrderStatus;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.Saga;
import io.temporal.workflow.Workflow;
import java.time.Duration;

/**
 * Episodes 7-8: the whole saga as one plain method. It reads like episode 1, but it
 * runs as durable execution: every activity result is recorded in Temporal's history,
 * and after a crash a new worker replays this method against that history. Steps that
 * already ran are not run again; execution carries on from where it stopped.
 *
 * <p>Workflow code must be deterministic (same history, same decisions): no clocks,
 * randomness or I/O here. Those belong in activities.
 */
public class OrderWorkflowImpl implements OrderWorkflow {

    private static final RetryOptions KEEP_TRYING = RetryOptions.newBuilder()
            .setInitialInterval(Duration.ofMillis(200))
            .setBackoffCoefficient(2)
            .setMaximumInterval(Duration.ofSeconds(5))
            .build();                                         // no attempt limit: outages end

    private final OrderActivities steps = Workflow.newActivityStub(OrderActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofSeconds(30))
                    .setRetryOptions(KEEP_TRYING)
                    .build());

    private final OrderActivities undo = Workflow.newActivityStub(OrderActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofSeconds(30))
                    .setRetryOptions(KEEP_TRYING.toBuilder().setMaximumAttempts(10).build())   // then a person looks
                    .build());

    private boolean picked;

    @Override
    public OrderStatus fulfil(FulfilmentInput input) {
        long id = input.orderId();
        var saga = new Saga(new Saga.Options.Builder().build());
        try {
            steps.charge(id);
            saga.addCompensation(undo::refund, id);

            // Episode 8: a step added while orders were in flight. Orders that already passed
            // this point (their history has no marker here) replay the old path.
            if (Workflow.getVersion("fraud-check", Workflow.DEFAULT_VERSION, 1) == 1) {
                steps.screenForFraud(id);
            }

            steps.reserve(id);
            saga.addCompensation(undo::release, id);

            steps.createLabel(id);
            saga.addCompensation(undo::voidLabel, id);

            if (input.pickRequired()) {
                steps.markAwaitingPick(id);
                // A durable timer plus a signal. No thread waits; the workflow can sleep for weeks.
                boolean pickedInTime = Workflow.await(Duration.ofMillis(input.pickDeadlineMillis()), () -> picked);
                if (!pickedInTime) {
                    return compensate(saga, id);
                }
            }

            steps.sendConfirmation(id);
            // Episode 9: another step added to a running workflow, so it gets a version too.
            if (Workflow.getVersion("loyalty", Workflow.DEFAULT_VERSION, 1) == 1) {
                steps.creditLoyalty(id);
            }
            steps.finish(id, OrderStatus.COMPLETED);
            return OrderStatus.COMPLETED;
        } catch (ActivityFailure stepFailedForGood) {
            return compensate(saga, id);
        }
    }

    @Override
    public void picked() {
        picked = true;
    }

    private OrderStatus compensate(Saga saga, long id) {
        try {
            saga.compensate();                                // in reverse order of registration
            steps.finish(id, OrderStatus.COMPENSATED);
            return OrderStatus.COMPENSATED;
        } catch (ActivityFailure undoKeptFailing) {
            steps.finish(id, OrderStatus.NEEDS_ATTENTION);
            return OrderStatus.NEEDS_ATTENTION;
        }
    }
}
