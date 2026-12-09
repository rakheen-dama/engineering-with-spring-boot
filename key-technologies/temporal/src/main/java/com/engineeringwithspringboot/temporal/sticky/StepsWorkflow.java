package com.engineeringwithspringboot.temporal.sticky;

import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/** Episode 8: a workflow with many small steps, so many workflow tasks. */
@WorkflowInterface
public interface StepsWorkflow {

    @WorkflowMethod
    int run(int steps);
}
