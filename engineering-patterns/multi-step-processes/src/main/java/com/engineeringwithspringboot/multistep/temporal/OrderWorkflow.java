package com.engineeringwithspringboot.multistep.temporal;

import com.engineeringwithspringboot.multistep.order.OrderStatus;
import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

@WorkflowInterface
public interface OrderWorkflow {

    @WorkflowMethod
    OrderStatus fulfil(FulfilmentInput input);

    /** Episode 5's warehouse pick, delivered through Temporal instead of our database. */
    @SignalMethod
    void picked();
}
