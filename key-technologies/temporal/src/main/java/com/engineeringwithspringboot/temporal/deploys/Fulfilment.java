package com.engineeringwithspringboot.temporal.deploys;

import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/** Episode 10: a shipment that waits for the warehouse, shipped in two releases of its code. */
@WorkflowInterface
public interface Fulfilment {

    @WorkflowMethod
    void ship(String orderId);

    @SignalMethod
    void dispatched();
}
