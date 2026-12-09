package com.engineeringwithspringboot.temporal.payments;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;

/**
 * If the worker doesn't report within the start-to-close timeout, Temporal assumes the attempt
 * is lost and schedules another. It can't know whether the first one took the money.
 */
public class PaymentWorkflowImpl implements PaymentWorkflow {

    private final Charge charge = Workflow.newActivityStub(Charge.class, ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofSeconds(2))
            .setRetryOptions(RetryOptions.newBuilder().setInitialInterval(Duration.ofMillis(500)).build())
            .build());

    @Override
    public void pay(String orderId, long amountCents) {
        charge.charge(orderId, amountCents);
    }
}
