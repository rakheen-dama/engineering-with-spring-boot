package com.engineeringwithspringboot.uber.matching.workflow;

import com.engineeringwithspringboot.uber.matching.MatchingProperties.Rules;
import com.engineeringwithspringboot.uber.matching.RideRequest;
import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/** One ride's search for a driver. Its id is the ride's, so there is one per ride, however often it is started. */
@WorkflowInterface
public interface MatchWorkflow {

    @WorkflowMethod
    void match(RideRequest ride, Rules rules);

    @SignalMethod
    void declined(String offerId);

    /** The ride has a driver, or its rider has given up. */
    @SignalMethod
    void closed();

    /** Episode 11: the region's batch has chosen a driver for this ride, nobody ({@code null}), or FAILED to choose. */
    @SignalMethod
    void chosen(String round, String driverId);
}
