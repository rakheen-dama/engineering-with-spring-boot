package com.engineeringwithspringboot.temporal.delivery;

import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;

/**
 * Sleeps until the carrier's webhook arrives as a signal. The wait adds nothing to the history,
 * however long it lasts; the signal adds one event and wakes the workflow.
 */
public class SignalledDelivery implements DeliveryWorkflow {

    private final DeliveryActivities activities = Workflow.newActivityStub(DeliveryActivities.class,
            ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofSeconds(5)).build());

    private boolean delivered;
    private String status = "IN_TRANSIT";

    @Override
    public void track(String orderId) {
        Workflow.await(() -> delivered);
        status = "DELIVERED";
        activities.requestReview(orderId);
        status = "REVIEW_REQUESTED";
    }

    @Override
    public void delivered() {
        delivered = true;
    }

    @Override
    public String status() {
        return status;
    }
}
