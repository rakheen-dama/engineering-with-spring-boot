package com.engineeringwithspringboot.multistep.checkpointed;

import com.engineeringwithspringboot.multistep.external.TransientFailure;
import com.engineeringwithspringboot.multistep.order.FulfillmentStrategy;
import com.engineeringwithspringboot.multistep.order.Recoverable;
import com.engineeringwithspringboot.multistep.steps.UnkeyedSteps;
import org.springframework.stereotype.Component;

/**
 * Episode 2: save progress after every step, and let a poller pick up orders whose
 * driver died. A crash between steps is now harmless.
 *
 * <p>The gap: a crash <em>inside</em> a step, after the gateway took the money but
 * before the checkpoint, means the step runs again. The steps aren't safe to
 * repeat, so the customer is charged twice.
 */
@Component("checkpointed")
public class CheckpointedStrategy implements FulfillmentStrategy, Recoverable {

    private final CheckpointedRunner runner;
    private final UnkeyedSteps steps;

    public CheckpointedStrategy(CheckpointedRunner runner, UnkeyedSteps steps) {
        this.runner = runner;
        this.steps = steps;
    }

    @Override
    public void start(long orderId) {
        resume(orderId);
    }

    @Override
    public void resume(long orderId) {
        try {
            runner.drive(orderId, steps);
        } catch (TransientFailure e) {
            // Leave it: the lease runs out and the recovery poller tries again.
        }
    }
}
