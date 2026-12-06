package com.engineeringwithspringboot.multistep.choreography;

import com.engineeringwithspringboot.multistep.order.OrderStatus;
import com.engineeringwithspringboot.multistep.order.OrderStore;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Nobody owns the whole flow, so "is this order done?" is just one more reaction:
 * a confirmation means completed, a refund means compensated.
 */
@Component
public class OrderStatusWorker {

    private static final String NAME = "order-status-worker";

    private final OrderEvents events;
    private final Reactions reactions;
    private final OrderStore store;

    public OrderStatusWorker(OrderEvents events, Reactions reactions, OrderStore store) {
        this.events = events;
        this.reactions = reactions;
        this.store = store;
    }

    @KafkaListener(topics = OrderEvents.TOPIC, groupId = NAME)
    void on(String message) {
        var event = events.parse(message);
        var finalStatus = switch (event.type()) {
            case CONFIRMATION_SENT -> OrderStatus.COMPLETED;
            case PAYMENT_REFUNDED -> OrderStatus.COMPENSATED;
            default -> null;
        };
        if (finalStatus != null) {
            reactions.react(NAME, event, null, order -> {
                store.finish(order.id(), finalStatus);
                return null;
            });
        }
    }
}
