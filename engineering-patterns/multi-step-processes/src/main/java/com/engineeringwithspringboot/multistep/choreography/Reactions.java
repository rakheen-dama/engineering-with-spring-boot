package com.engineeringwithspringboot.multistep.choreography;

import com.engineeringwithspringboot.multistep.order.Order;
import com.engineeringwithspringboot.multistep.order.OrderStore;
import com.engineeringwithspringboot.multistep.support.Action;
import java.util.Map;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The shape every worker shares: skip events we've handled, do the work (an
 * idempotent step), then record it and publish the next event.
 */
@Component
public class Reactions {

    private final Inbox inbox;
    private final OrderStore store;
    private final Map<String, EventPublisher> publishers;

    public Reactions(Inbox inbox, OrderStore store, Map<String, EventPublisher> publishers) {
        this.inbox = inbox;
        this.store = store;
        this.publishers = publishers;
    }

    public void react(String worker, OrderEvent event, @Nullable Action action,
                      Function<Order, OrderEvent.@Nullable Type> work) {
        if (inbox.seen(worker, event.eventId())) {
            return;
        }
        var order = store.get(event.orderId());
        var next = work.apply(order);          // throws on a crash or outage: Kafka redelivers the event
        publishers.get(order.strategy()).handled(worker, event, action, next);
    }
}
