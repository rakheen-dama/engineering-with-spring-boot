package com.engineeringwithspringboot.temporal.delivery;

import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/** Episode 5: wait for the carrier to deliver the parcel, then ask the customer for a review. */
@WorkflowInterface
public interface DeliveryWorkflow {

    @WorkflowMethod
    void track(String orderId);

    /** The carrier's webhook, delivered into the workflow's history. */
    @SignalMethod
    void delivered();

    /** Answered from the workflow's state by a worker. Not recorded in the history. */
    @QueryMethod
    String status();
}
