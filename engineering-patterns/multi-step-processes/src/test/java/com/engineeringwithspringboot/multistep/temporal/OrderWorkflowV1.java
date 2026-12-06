package com.engineeringwithspringboot.multistep.temporal;

import com.engineeringwithspringboot.multistep.order.OrderStatus;
import io.temporal.activity.ActivityOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.Saga;
import io.temporal.workflow.Workflow;
import java.time.Duration;

/**
 * The order workflow as it was deployed in episode 7, before the fraud check. Kept so
 * a test can produce the history of an order that was "already running" when episode
 * 8's change shipped.
 */
public class OrderWorkflowV1 implements OrderWorkflow {

    private final OrderActivities steps = Workflow.newActivityStub(OrderActivities.class,
            ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofSeconds(30)).build());

    private boolean picked;

    @Override
    public OrderStatus fulfil(FulfilmentInput input) {
        long id = input.orderId();
        var saga = new Saga(new Saga.Options.Builder().build());
        try {
            steps.charge(id);
            saga.addCompensation(steps::refund, id);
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
