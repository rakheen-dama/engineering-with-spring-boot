package com.engineeringwithspringboot.multistep.saga;

import static com.engineeringwithspringboot.multistep.support.FailureInjector.Moment.STEP_RECORDED;

import com.engineeringwithspringboot.multistep.MultiStepProperties;
import com.engineeringwithspringboot.multistep.external.PermanentFailure;
import com.engineeringwithspringboot.multistep.external.TransientFailure;
import com.engineeringwithspringboot.multistep.order.FulfillmentStrategy;
import com.engineeringwithspringboot.multistep.order.Order;
import com.engineeringwithspringboot.multistep.order.OrderStatus;
import com.engineeringwithspringboot.multistep.order.OrderStore;
import com.engineeringwithspringboot.multistep.order.Recoverable;
import com.engineeringwithspringboot.multistep.order.Step;
import com.engineeringwithspringboot.multistep.steps.IdempotentSteps;
import com.engineeringwithspringboot.multistep.support.FailureInjector;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * Episodes 4-5: a hand-rolled, orchestrated saga. The orders table is the coordinator's memory.
 *
 * <ul>
 *   <li>Forward: run {@code next_step}, checkpoint, repeat (episodes 2-3).</li>
 *   <li>A step fails for good: switch to COMPENSATING and walk {@code undo_step}
 *       backwards (void label, release stock, refund), checkpointing each undo.
 *       Undos are idempotent and retried; one that keeps failing goes to a person.</li>
 *   <li>Episode 5: at PICK the order parks as AWAITING_PICK with a deadline. The pick
 *       can arrive on any instance because nothing about the wait is in memory.</li>
 * </ul>
 */
@Component("saga")
public class SagaStrategy implements FulfillmentStrategy, Recoverable {

    /** After this many failed tries at one undo, stop and ask a human. */
    static final int MAX_UNDO_ATTEMPTS = 10;

    private final OrderStore store;
    private final IdempotentSteps steps;
    private final FailureInjector failures;
    private final Duration pickDeadline;

    public SagaStrategy(OrderStore store, IdempotentSteps steps, FailureInjector failures, MultiStepProperties properties) {
        this.store = store;
        this.steps = steps;
        this.failures = failures;
        this.pickDeadline = properties.pickDeadline();
    }

    @Override
    public void start(long orderId) {
        resume(orderId);
    }

    @Override
    public boolean waitsForPick() {
        return true;
    }

    @Override
    public void picked(long orderId) {
        if (store.picked(orderId)) {      // false for a duplicate, or a pick that missed the deadline
            resume(orderId);
        }
    }

    @Override
    public void resume(long orderId) {
        try {
            drive(orderId);
        } catch (TransientFailure e) {
            // Leave it: the lease runs out and the recovery poller tries again.
        }
    }

    private void drive(long orderId) {
        boolean moved = true;
        while (moved) {
            var order = store.get(orderId);
            moved = switch (order.status()) {
                case IN_PROGRESS -> forward(order);
                case COMPENSATING -> backward(order);
                default -> false;       // waiting for the warehouse, or finished
            };
        }
    }

    private boolean forward(Order order) {
        var step = order.nextStep();
        switch (step) {
            case DONE -> {
                store.finish(order.id(), OrderStatus.COMPLETED);
                return false;
            }
            case PICK -> {
                store.awaitPick(order.id(), pickDeadline);
                return false;
            }
            default -> {
                try {
                    steps.perform(order, step);
                } catch (PermanentFailure e) {
                    return store.startCompensating(order.id(), step, step.previousUndoable());
                }
                boolean advanced = store.advance(order.id(), step, step.next(order.pickRequired()));
                failures.maybeCrash(order.id(), step.action(), STEP_RECORDED);
                return advanced;
            }
        }
    }

    private boolean backward(Order order) {
        var undo = order.undoStep();
        if (undo == null) {
            store.finish(order.id(), OrderStatus.COMPENSATED);
            return false;
        }
        try {
            steps.undo(order, undo);
        } catch (TransientFailure e) {
            if (order.attempts() >= MAX_UNDO_ATTEMPTS) {
                store.finish(order.id(), OrderStatus.NEEDS_ATTENTION);
                return false;
            }
            throw e;
        }
        boolean recorded = store.undone(order.id(), undo, undo.previousUndoable());
        failures.maybeCrash(order.id(), undo.undoAction(), STEP_RECORDED);
        return recorded;
    }
}
