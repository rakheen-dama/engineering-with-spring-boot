package com.engineeringwithspringboot.multistep.saga;

import com.engineeringwithspringboot.multistep.MultiStepProperties;
import com.engineeringwithspringboot.multistep.order.FulfillmentStrategy;
import com.engineeringwithspringboot.multistep.order.Order;
import com.engineeringwithspringboot.multistep.order.OrderStatus;
import com.engineeringwithspringboot.multistep.order.OrderStore;
import com.engineeringwithspringboot.multistep.order.Step;
import com.engineeringwithspringboot.multistep.steps.IdempotentSteps;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * Episode 5, the tempting version: charge, reserve and label, then park a future
 * in a map and wait for the warehouse to complete it. On one server it works.
 *
 * <p>Behind a load balancer the pick lands on whichever instance is free. That
 * instance's map is empty, so the pick is dropped, the deadline passes, and an order
 * the warehouse already picked is cancelled and refunded.
 */
@Component("in-memory-wait")
public class InMemoryWaitStrategy implements FulfillmentStrategy {

    private final Map<Long, CompletableFuture<Void>> waitingForPick = new ConcurrentHashMap<>();

    private final OrderStore store;
    private final IdempotentSteps steps;
    private final Duration pickDeadline;

    public InMemoryWaitStrategy(OrderStore store, IdempotentSteps steps, MultiStepProperties properties) {
        this.store = store;
        this.steps = steps;
        this.pickDeadline = properties.pickDeadline();
    }

    @Override
    public void start(long orderId) {
        var order = store.get(orderId);
        steps.perform(order, Step.CHARGE);
        steps.perform(order, Step.RESERVE);
        steps.perform(order, Step.LABEL);
        store.markAwaitingPick(orderId);

        var pick = new CompletableFuture<Void>();
        waitingForPick.put(orderId, pick);
        pick.orTimeout(pickDeadline.toMillis(), TimeUnit.MILLISECONDS)
                .whenComplete((picked, timedOut) -> {
                    waitingForPick.remove(orderId);
                    if (timedOut == null) {
                        steps.perform(order, Step.EMAIL);
                        store.finish(orderId, OrderStatus.COMPLETED);
                    } else {
                        cancel(order);
                    }
                });
    }

    @Override
    public boolean waitsForPick() {
        return true;
    }

    @Override
    public void picked(long orderId) {
        var pick = waitingForPick.get(orderId);
        if (pick != null) {
            pick.complete(null);
        }
        // else: the order is waiting on some other instance (or nowhere). The pick is lost.
    }

    private void cancel(Order order) {
        steps.undo(order, Step.LABEL);
        steps.undo(order, Step.RESERVE);
        steps.undo(order, Step.CHARGE);
        store.finish(order.id(), OrderStatus.COMPENSATED);
    }
}
