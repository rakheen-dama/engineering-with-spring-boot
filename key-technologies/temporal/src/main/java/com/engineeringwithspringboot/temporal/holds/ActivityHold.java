package com.engineeringwithspringboot.temporal.holds;

import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;

/**
 * ❌ Waits inside an activity. The wait is real code on a real worker thread, so every open hold
 * takes one of the worker's activity slots for the whole hold. When the slots run out, new holds
 * queue behind old ones.
 */
public class ActivityHold implements HoldWorkflow {

    private final HoldActivities activities = Workflow.newActivityStub(HoldActivities.class, ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofHours(1))
            .setHeartbeatTimeout(Duration.ofSeconds(2)) // a long activity must heartbeat, or a dead worker goes unnoticed for an hour
            .build());

    @Override
    public String hold(String holdId, Duration holdFor) {
        activities.reserve(holdId);
        if (activities.waitForPayment(holdId, holdFor)) {
            activities.confirm(holdId);
            return "PAID";
        }
        activities.release(holdId);
        return "RELEASED";
    }

    @Override
    public void paid() {
        // never heard: payments arrive through the database row that waitForPayment polls
    }
}
