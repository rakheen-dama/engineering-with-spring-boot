package com.engineeringwithspringboot.temporal.sticky;

import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;

/**
 * Each step ends a workflow task. With the run's state cached on the worker, the next task only
 * applies the new events. Without it, the worker fetches the whole history and replays every
 * earlier step first, so the work per task grows with the length of the history.
 */
public class StepsWorkflowImpl implements StepsWorkflow {

    private final StepActivities activities = Workflow.newActivityStub(StepActivities.class,
            ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofSeconds(5)).build());

    @Override
    public int run(int steps) {
        var total = 0;
        for (int i = 0; i < steps; i++) total += activities.step(i);
        return total;
    }
}
