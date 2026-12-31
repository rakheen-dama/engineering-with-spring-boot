package com.engineeringwithspringboot.showcase.uber.matching.search;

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

    /** The ride has a driver, or it is over. */
    @SignalMethod
    void closed();

    /** The region's batch has chosen a driver for this ride, nobody ({@code null}), or it couldn't choose ({@link BatchWorkflow#FAILED}). */
    @SignalMethod
    void chosen(String round, String driverId);
}
