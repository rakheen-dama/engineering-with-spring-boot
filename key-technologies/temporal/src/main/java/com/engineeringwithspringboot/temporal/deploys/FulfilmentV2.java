package com.engineeringwithspringboot.temporal.deploys;

import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;

/**
 * Release 2 adds a fraud check before the stock is reserved. A history written by release 1
 * starts with Reserve, where this code expects FraudCheck: replaying one on this code fails.
 */
public class FulfilmentV2 implements Fulfilment {

    private final FulfilmentActivities activities = Workflow.newActivityStub(FulfilmentActivities.class,
            ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofSeconds(5)).build());

    private boolean dispatched;

    @Override
    public void ship(String orderId) {
        activities.fraudCheck(orderId);
        activities.reserve(orderId);
        Workflow.await(() -> dispatched);
        activities.send(orderId);
    }

    @Override
    public void dispatched() {
        dispatched = true;
    }
}
