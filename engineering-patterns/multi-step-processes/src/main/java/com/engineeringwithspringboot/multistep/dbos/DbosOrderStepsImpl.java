package com.engineeringwithspringboot.multistep.dbos;

import static com.engineeringwithspringboot.multistep.support.FailureInjector.Moment.STEP_RECORDED;

import com.engineeringwithspringboot.multistep.external.FraudCheck;
import com.engineeringwithspringboot.multistep.external.PermanentFailure;
import com.engineeringwithspringboot.multistep.order.OrderStatus;
import com.engineeringwithspringboot.multistep.order.OrderStore;
import com.engineeringwithspringboot.multistep.order.Step;
import com.engineeringwithspringboot.multistep.steps.IdempotentSteps;
import com.engineeringwithspringboot.multistep.support.FailureInjector;
import org.springframework.stereotype.Component;

/** Episode 3's idempotent steps again: DBOS may run a step twice if it dies before saving the result. */
@Component
public class DbosOrderStepsImpl implements DbosOrderSteps {

    private final OrderStore store;
    private final IdempotentSteps steps;
    private final FraudCheck fraudCheck;
    private final FailureInjector failures;

    public DbosOrderStepsImpl(OrderStore store, IdempotentSteps steps, FraudCheck fraudCheck, FailureInjector failures) {
        this.store = store;
        this.steps = steps;
        this.fraudCheck = fraudCheck;
        this.failures = failures;
    }

    @Override
    public boolean charge(long orderId) {
        return forward(orderId, Step.CHARGE);
    }

    @Override
    public boolean screenForFraud(long orderId) {
        try {
            fraudCheck.screen(orderId, store.get(orderId).amountCents());
            return true;
        } catch (PermanentFailure refused) {
            return false;
        }
    }

    @Override
    public boolean reserve(long orderId) {
        return forward(orderId, Step.RESERVE);
    }

    @Override
    public boolean createLabel(long orderId) {
        return forward(orderId, Step.LABEL);
    }

    @Override
    public boolean sendConfirmation(long orderId) {
        return forward(orderId, Step.EMAIL);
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
    public void markAwaitingPick(long orderId) {
        store.markAwaitingPick(orderId);
    }

    @Override
    public void finish(long orderId, OrderStatus status) {
        store.finish(orderId, status);
    }

    private boolean forward(long orderId, Step step) {
        try {
            steps.perform(store.get(orderId), step);
        } catch (PermanentFailure e) {
            return false;
        }
        // The process dies after the step, before DBOS saves its result: the step runs again.
        failures.maybeCrash(orderId, step.action(), STEP_RECORDED);
        return true;
    }
}
