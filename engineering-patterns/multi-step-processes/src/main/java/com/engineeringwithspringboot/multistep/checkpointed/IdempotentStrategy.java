package com.engineeringwithspringboot.multistep.checkpointed;

import com.engineeringwithspringboot.multistep.external.TransientFailure;
import com.engineeringwithspringboot.multistep.order.FulfillmentStrategy;
import com.engineeringwithspringboot.multistep.order.Recoverable;
import com.engineeringwithspringboot.multistep.steps.IdempotentSteps;
import org.springframework.stereotype.Component;

/**
 * Episode 3: the same checkpoints and recovery poller as episode 2, with steps that
 * are safe to repeat. A step that runs twice has the effect of running once.
 *
 * <p>The gap: when a step fails for good (out of stock), the order is marked FAILED
 * and the charge stays on the customer's card. That's episode 4.
 */
@Component("idempotent")
public class IdempotentStrategy implements FulfillmentStrategy, Recoverable {

    private final CheckpointedRunner runner;
    private final IdempotentSteps steps;

    public IdempotentStrategy(CheckpointedRunner runner, IdempotentSteps steps) {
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
