package com.engineeringwithspringboot.multistep.naive;

import static com.engineeringwithspringboot.multistep.support.FailureInjector.Moment.STEP_RECORDED;

import com.engineeringwithspringboot.multistep.external.PermanentFailure;
import com.engineeringwithspringboot.multistep.external.TransientFailure;
import com.engineeringwithspringboot.multistep.order.FulfillmentStrategy;
import com.engineeringwithspringboot.multistep.order.OrderStatus;
import com.engineeringwithspringboot.multistep.order.OrderStore;
import com.engineeringwithspringboot.multistep.order.Step;
import com.engineeringwithspringboot.multistep.steps.UnkeyedSteps;
import com.engineeringwithspringboot.multistep.support.FailureInjector;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Episode 1: walk the steps top to bottom inside the request, the way you'd write it
 * on a whiteboard. Looks fine. Two problems:
 *
 * <ol>
 *   <li>Progress lives only in this thread. If the process dies after the charge,
 *       nothing remembers the order: the customer has paid and nothing ships.</li>
 *   <li>When a later step fails, the catch block reports the failure and stops.
 *       The charge is never refunded.</li>
 * </ol>
 */
@Component("naive")
public class NaiveStrategy implements FulfillmentStrategy {

    private static final List<Step> STEPS = List.of(Step.CHARGE, Step.RESERVE, Step.LABEL, Step.EMAIL);

    private final OrderStore store;
    private final UnkeyedSteps steps;
    private final FailureInjector failures;

    public NaiveStrategy(OrderStore store, UnkeyedSteps steps, FailureInjector failures) {
        this.store = store;
        this.steps = steps;
        this.failures = failures;
    }

    @Override
    public void start(long orderId) {
        var order = store.get(orderId);
        try {
            for (var step : STEPS) {
                steps.perform(order, step);
                failures.maybeCrash(orderId, step.action(), STEP_RECORDED);   // nothing recorded, but the demo can die here
            }
            store.finish(orderId, OrderStatus.COMPLETED);
        } catch (PermanentFailure | TransientFailure e) {
            store.finish(orderId, OrderStatus.FAILED);   // ...and the money we already took?
        }
    }
}
