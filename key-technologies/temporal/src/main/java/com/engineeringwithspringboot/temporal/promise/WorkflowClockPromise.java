package com.engineeringwithspringboot.temporal.promise;

import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.time.Instant;

/**
 * Reads the workflow's clock: the time Temporal recorded for the current workflow task. A replay
 * gets the same times back from the history, so it makes the same decisions.
 */
public class WorkflowClockPromise implements DeliveryPromiseWorkflow {

    private final PromiseActivities activities = Workflow.newActivityStub(PromiseActivities.class,
            ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofSeconds(5)).build());

    @Override
    public void fulfil(String orderId) {
        var placedAt = now();
        Workflow.sleep(PICKING);
        if (Duration.between(placedAt, now()).compareTo(PROMISE) > 0) {
            activities.apologise(orderId);
        }
        activities.dispatch(orderId);
        Workflow.sleep(IN_TRANSIT);
        activities.confirmDelivered(orderId);
    }

    private static Instant now() {
        return Instant.ofEpochMilli(Workflow.currentTimeMillis());
    }
}
