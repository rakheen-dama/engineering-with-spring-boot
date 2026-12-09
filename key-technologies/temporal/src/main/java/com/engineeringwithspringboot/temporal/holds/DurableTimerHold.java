package com.engineeringwithspringboot.temporal.holds;

import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;

/**
 * Waits on a durable timer. Temporal stores the timer (a row in the cluster's database) and the
 * worker forgets about this hold until the timer fires or the payment signal arrives.
 */
public class DurableTimerHold implements HoldWorkflow {

    private final HoldActivities activities = Workflow.newActivityStub(HoldActivities.class, ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofSeconds(5))
            .build());

    private boolean paid;

    @Override
    public String hold(String holdId, Duration holdFor) {
        activities.reserve(holdId);
        if (Workflow.await(holdFor, () -> paid)) {
            activities.confirm(holdId);
            return "PAID";
        }
        activities.release(holdId);
        return "RELEASED";
    }

    @Override
    public void paid() {
        paid = true;
    }
}
