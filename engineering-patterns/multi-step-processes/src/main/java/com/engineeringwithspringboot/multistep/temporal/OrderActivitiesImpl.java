package com.engineeringwithspringboot.multistep.temporal;

import static com.engineeringwithspringboot.multistep.support.FailureInjector.Moment.STEP_RECORDED;

import com.engineeringwithspringboot.multistep.external.FraudCheck;
import com.engineeringwithspringboot.multistep.external.PermanentFailure;
import com.engineeringwithspringboot.multistep.loyalty.LoyaltyProgram;
import com.engineeringwithspringboot.multistep.order.OrderRequest;
import com.engineeringwithspringboot.multistep.order.OrderStatus;
import com.engineeringwithspringboot.multistep.order.OrderStore;
import com.engineeringwithspringboot.multistep.order.Step;
import com.engineeringwithspringboot.multistep.steps.IdempotentSteps;
import com.engineeringwithspringboot.multistep.support.FailureInjector;
import io.temporal.failure.ApplicationFailure;
import org.springframework.stereotype.Component;

/**
 * Activities are ordinary Spring code. A {@link PermanentFailure} is reported as
 * non-retryable, so the workflow compensates; anything else (an outage, a crash)
 * is retried by Temporal.
 */
@Component
public class OrderActivitiesImpl implements OrderActivities {

    private final OrderStore store;
    private final IdempotentSteps steps;
    private final FraudCheck fraudCheck;
    private final FailureInjector failures;
    private final LoyaltyProgram loyalty;

    public OrderActivitiesImpl(OrderStore store, IdempotentSteps steps, FraudCheck fraudCheck, FailureInjector failures,
                               LoyaltyProgram loyalty) {
        this.store = store;
        this.steps = steps;
        this.fraudCheck = fraudCheck;
        this.failures = failures;
        this.loyalty = loyalty;
    }

    @Override
    public void charge(long orderId) {
        forward(orderId, Step.CHARGE);
    }

    @Override
    public void screenForFraud(long orderId) {
        var order = store.get(orderId);
        nonRetryable(() -> fraudCheck.screen(orderId, order.amountCents()));
    }

    @Override
    public void reserve(long orderId) {
        forward(orderId, Step.RESERVE);
    }

    @Override
    public void createLabel(long orderId) {
        forward(orderId, Step.LABEL);
    }

    @Override
    public void sendConfirmation(long orderId) {
        forward(orderId, Step.EMAIL);
    }

    @Override
    public void refund(long orderId) {
        steps.undo(store.get(orderId), Step.CHARGE);
    }

    @Override
    public void release(long orderId) {
        steps.undo(store.get(orderId), Step.RESERVE);
    }

    @Override
    public void voidLabel(long orderId) {
        steps.undo(store.get(orderId), Step.LABEL);
    }

    @Override
    public void creditLoyalty(long orderId) {
        var order = store.get(orderId);
        if (OrderRequest.GUEST.equals(order.customerId())) {
            return;                                   // anonymous orders earn nothing (and don't share one hot workflow)
        }
        loyalty.orderCompleted(order.customerId(), orderId, order.amountCents());   // the award itself is idempotent per order
    }

    @Override
    public void markAwaitingPick(long orderId) {
        store.markAwaitingPick(orderId);
    }

    @Override
    public void finish(long orderId, OrderStatus status) {
        store.finish(orderId, status);
    }

    private void forward(long orderId, Step step) {
        nonRetryable(() -> steps.perform(store.get(orderId), step));
        // The worker dies after the step, before Temporal hears it finished: Temporal retries the attempt.
        failures.maybeCrash(orderId, step.action(), STEP_RECORDED);
    }

    private static void nonRetryable(Runnable step) {
        try {
            step.run();
        } catch (PermanentFailure e) {
            throw ApplicationFailure.newNonRetryableFailure(e.getMessage(), "PermanentFailure");
        }
    }
}
