package com.engineeringwithspringboot.temporal.address;

import io.temporal.workflow.UpdateMethod;
import io.temporal.workflow.UpdateValidatorMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

@WorkflowInterface
public interface UpdatableShipment extends Shipment {

    @WorkflowMethod
    void ship(String orderId, String address);

    /** Request and response: the caller waits for the workflow's answer. */
    @UpdateMethod
    String changeAddress(String address);

    /** Runs first. Throwing rejects the update, and a rejected update is never written to the history. */
    @UpdateValidatorMethod(updateName = "changeAddress")
    void validateChangeAddress(String address);
}
