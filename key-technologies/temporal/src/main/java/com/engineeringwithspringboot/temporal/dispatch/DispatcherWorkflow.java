package com.engineeringwithspringboot.temporal.dispatch;

import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.UpdateMethod;
import io.temporal.workflow.UpdateValidatorMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/** One long-running workflow per city that every ride request is signalled into. */
@WorkflowInterface
public interface DispatcherWorkflow {

    @WorkflowMethod
    void run(String city);

    @SignalMethod
    void requestRide(RideRequest ride);

    @UpdateMethod
    void respond(DriverAnswer answer);

    @UpdateValidatorMethod(updateName = "respond")
    void validateRespond(DriverAnswer answer);
}
