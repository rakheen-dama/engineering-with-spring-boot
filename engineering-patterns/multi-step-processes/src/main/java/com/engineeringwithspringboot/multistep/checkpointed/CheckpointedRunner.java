package com.engineeringwithspringboot.multistep.checkpointed;

import static com.engineeringwithspringboot.multistep.support.FailureInjector.Moment.STEP_RECORDED;

import com.engineeringwithspringboot.multistep.external.PermanentFailure;
import com.engineeringwithspringboot.multistep.order.OrderStatus;
import com.engineeringwithspringboot.multistep.order.OrderStore;
import com.engineeringwithspringboot.multistep.order.Step;
import com.engineeringwithspringboot.multistep.steps.OrderSteps;
import com.engineeringwithspringboot.multistep.support.FailureInjector;
import org.springframework.stereotype.Component;

/**
 * Episodes 2-3: a state machine whose state lives in the orders table. Run the next
 * step, write down that it's done, repeat. Whoever drives the order (the request
 * thread, or the recovery poller after a crash) starts from {@code next_step}.
 */
@Component
public class CheckpointedRunner {

    private final OrderStore store;
    private final FailureInjector failures;

    public CheckpointedRunner(OrderStore store, FailureInjector failures) {
        this.store = store;
        this.failures = failures;
    }

    /** Runs forward from wherever the order is. A {@code TransientFailure} escapes: the poller retries later. */
    public void drive(long orderId, OrderSteps steps) {
        while (true) {
            var order = store.get(orderId);
            if (order.status() != OrderStatus.IN_PROGRESS) {
                return;
            }
            var step = order.nextStep();
            if (step == Step.DONE) {
                store.finish(orderId, OrderStatus.COMPLETED);
                return;
            }
            try {
                steps.perform(order, step);
            } catch (PermanentFailure e) {
                store.finish(orderId, OrderStatus.FAILED);    // no compensation yet: that's episode 4
                return;
            }
            // The checkpoint. A crash before this line means the step will run again.
            if (!store.advance(orderId, step, step.next(order.pickRequired()))) {
                return;                                       // someone else moved the order on: they own it now
            }
            failures.maybeCrash(orderId, step.action(), STEP_RECORDED);
        }
    }
}
