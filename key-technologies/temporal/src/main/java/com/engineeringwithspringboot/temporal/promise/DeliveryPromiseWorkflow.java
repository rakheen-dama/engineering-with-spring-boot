package com.engineeringwithspringboot.temporal.promise;

import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import java.time.Duration;

/**
 * Episode 2. We promise to dispatch within {@link #PROMISE}. Picking takes {@link #PICKING}, so
 * every order misses the promise and gets an apology, then ships, then waits {@link #IN_TRANSIT}.
 */
@WorkflowInterface
public interface DeliveryPromiseWorkflow {

    Duration PROMISE = Duration.ofSeconds(1);
    Duration PICKING = Duration.ofSeconds(2);
    Duration IN_TRANSIT = Duration.ofSeconds(5); // long enough for the test to restart the worker before it ends

    @WorkflowMethod
    void fulfil(String orderId);
}
