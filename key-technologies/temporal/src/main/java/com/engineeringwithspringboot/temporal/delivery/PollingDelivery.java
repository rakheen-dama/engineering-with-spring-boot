package com.engineeringwithspringboot.temporal.delivery;

import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;

/**
 * ❌ Asks the carrier every second. Each poll is an activity and a timer, about eleven events,
 * so the history grows with the time the parcel spends in transit, until Temporal's history
 * limit ends the workflow (51,200 events by default).
 */
public class PollingDelivery implements DeliveryWorkflow {

    private final DeliveryActivities activities = Workflow.newActivityStub(DeliveryActivities.class,
            ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofSeconds(5)).build());

    private String status = "IN_TRANSIT";

    @Override
    public void track(String orderId) {
        while (!activities.isDelivered(orderId)) {
            Workflow.sleep(Duration.ofSeconds(1));
        }
        status = "DELIVERED";
        activities.requestReview(orderId);
        status = "REVIEW_REQUESTED";
    }

    @Override
    public void delivered() {
        // not used: this version finds out by polling
    }

    @Override
    public String status() {
        return status;
    }
}
