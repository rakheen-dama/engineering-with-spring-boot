package com.engineeringwithspringboot.temporal.address;

import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

@WorkflowInterface
public interface SignalledShipment extends Shipment {

    @WorkflowMethod
    void ship(String orderId, String address);

    /** Fire and forget: Temporal records the signal and returns, before the workflow has even seen it. */
    @SignalMethod
    void changeAddress(String address);
}
