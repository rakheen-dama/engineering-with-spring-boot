package com.engineeringwithspringboot.temporal.dispatch;

import io.temporal.workflow.UpdateMethod;
import io.temporal.workflow.UpdateValidatorMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/** One workflow per ride request: its own id, its own short history, its own shard. */
@WorkflowInterface
public interface RideWorkflow {

    @WorkflowMethod
    String dispatch(RideRequest ride);

    @UpdateMethod
    void respond(DriverAnswer answer);

    @UpdateValidatorMethod(updateName = "respond")
    void validateRespond(DriverAnswer answer);
}
