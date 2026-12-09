package com.engineeringwithspringboot.temporal.orders;

import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;

/**
 * Reads like a plain method. Each call to an activity becomes three events in the history
 * (scheduled, started, completed). After a crash a new worker runs this method again from the
 * top, and every activity that already completed returns its recorded result instead of running.
 */
public class OrderWorkflowImpl implements OrderWorkflow {

    private final OrderActivities activities = Workflow.newActivityStub(OrderActivities.class,
            ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofSeconds(5)).build());

    @Override
    public String place(OrderRequest order) {
        activities.charge(order.orderId(), order.amountCents());
        activities.reserve(order.orderId(), order.sku());
        return activities.ship(order.orderId());
    }
}
