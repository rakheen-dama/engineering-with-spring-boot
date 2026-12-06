package com.engineeringwithspringboot.multistep.temporal.versioning;

import com.engineeringwithspringboot.multistep.order.OrderStatus;
import com.engineeringwithspringboot.multistep.temporal.FulfilmentInput;
import com.engineeringwithspringboot.multistep.temporal.OrderActivities;
import com.engineeringwithspringboot.multistep.temporal.OrderWorkflow;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.Saga;
import io.temporal.workflow.Workflow;
import java.time.Duration;

/**
 * Episode 8, the tempting change: just add the fraud check. New orders are fine.
 * But an order that was already running has a history in which RESERVE followed
 * CHARGE. Replayed against this code, the workflow now asks for a fraud check at
 * that point, the history says otherwise, and Temporal stops the workflow with a
 * non-determinism error.
 *
 * <p>Not registered on any worker; it exists to be replayed in a test.
 */
public class UnversionedOrderWorkflow implements OrderWorkflow {

    private final OrderActivities steps = Workflow.newActivityStub(OrderActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofSeconds(30))
                    .setRetryOptions(RetryOptions.newBuilder().setInitialInterval(Duration.ofMillis(200)).build())
                    .build());

    private boolean picked;

    @Override
    public OrderStatus fulfil(FulfilmentInput input) {
        long id = input.orderId();
        var saga = new Saga(new Saga.Options.Builder().build());
        try {
            steps.charge(id);
            saga.addCompensation(steps::refund, id);

            steps.screenForFraud(id);                        // the new step, unconditionally

            steps.reserve(id);
            saga.addCompensation(steps::release, id);

            steps.createLabel(id);
            saga.addCompensation(steps::voidLabel, id);

            if (input.pickRequired()) {
                steps.markAwaitingPick(id);
                if (!Workflow.await(Duration.ofMillis(input.pickDeadlineMillis()), () -> picked)) {
                    saga.compensate();
                    steps.finish(id, OrderStatus.COMPENSATED);
                    return OrderStatus.COMPENSATED;
                }
            }
            steps.sendConfirmation(id);
            steps.finish(id, OrderStatus.COMPLETED);
            return OrderStatus.COMPLETED;
        } catch (ActivityFailure e) {
            saga.compensate();
            steps.finish(id, OrderStatus.COMPENSATED);
            return OrderStatus.COMPENSATED;
        }
    }

    @Override
    public void picked() {
        picked = true;
    }
}
