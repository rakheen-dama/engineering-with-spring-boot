package com.engineeringwithspringboot.temporal.holds;

import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import java.time.Duration;

/** Episode 4: hold one unit of stock until it is paid for, or release it when the hold expires. */
@WorkflowInterface
public interface HoldWorkflow {

    /** @return PAID or RELEASED */
    @WorkflowMethod
    String hold(String holdId, Duration holdFor);

    @SignalMethod
    void paid();
}
