package com.engineeringwithspringboot.temporal.promise;

import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.time.Instant;

/**
 * ❌ Reads the machine's clock. The first run sees two seconds pass and schedules the apology.
 * A replay (a new worker, after a deploy or a crash) runs the same lines in milliseconds, sees no
 * delay, skips the apology, and no longer matches the history: a non-deterministic error.
 */
public class WallClockPromise implements DeliveryPromiseWorkflow {

    private final PromiseActivities activities = Workflow.newActivityStub(PromiseActivities.class,
            ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofSeconds(5)).build());

    @Override
    public void fulfil(String orderId) {
        var placedAt = Instant.now();
        Workflow.sleep(PICKING);
        if (Duration.between(placedAt, Instant.now()).compareTo(PROMISE) > 0) {
            activities.apologise(orderId);
        }
        activities.dispatch(orderId);
        Workflow.sleep(IN_TRANSIT);
        activities.confirmDelivered(orderId);
    }
}
