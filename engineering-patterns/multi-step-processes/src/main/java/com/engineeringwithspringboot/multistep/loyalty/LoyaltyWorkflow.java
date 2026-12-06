package com.engineeringwithspringboot.multistep.loyalty;

import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * Episode 9: one workflow per customer that never finishes. Every completed order
 * is a signal; the workflow awards points, moves the customer between tiers, and
 * wipes the balance after a year with no orders.
 */
@WorkflowInterface
public interface LoyaltyWorkflow {

    @WorkflowMethod
    void run(LoyaltyState state);

    @SignalMethod
    void orderCompleted(long orderId, long amountCents);
}
