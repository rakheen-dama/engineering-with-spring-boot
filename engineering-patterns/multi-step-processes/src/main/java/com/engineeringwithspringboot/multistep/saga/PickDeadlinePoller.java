package com.engineeringwithspringboot.multistep.saga;

import com.engineeringwithspringboot.multistep.order.OrderStore;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Episode 5: a durable timer is just a row with a {@code wake_at}. When it passes
 * with no pick, the order switches to COMPENSATING; the saga does the undoing.
 * The switch is a conditional UPDATE, so a pick racing the deadline either wins or
 * loses cleanly.
 */
@Component
public class PickDeadlinePoller {

    private final OrderStore store;
    private final SagaStrategy saga;

    public PickDeadlinePoller(OrderStore store, SagaStrategy saga) {
        this.store = store;
        this.saga = saga;
    }

    @Scheduled(fixedDelayString = "${multistep.recovery-interval}")
    public void cancelOrdersNobodyPicked() {
        for (long orderId : store.expirePickDeadlines("saga")) {
            saga.resume(orderId);
        }
    }
}
