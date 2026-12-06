package com.engineeringwithspringboot.multistep.choreography;

import static com.engineeringwithspringboot.multistep.choreography.OrderEvent.Type.PAYMENT_CHARGED;
import static com.engineeringwithspringboot.multistep.choreography.OrderEvent.Type.PAYMENT_REFUNDED;

import com.engineeringwithspringboot.multistep.order.Step;
import com.engineeringwithspringboot.multistep.steps.IdempotentSteps;
import com.engineeringwithspringboot.multistep.support.Action;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Charges when an order is placed; refunds when stock can't be had or has been given back. */
@Component
public class PaymentWorker {

    private static final String NAME = "payment-worker";

    private final OrderEvents events;
    private final Reactions reactions;
    private final IdempotentSteps steps;

    public PaymentWorker(OrderEvents events, Reactions reactions, IdempotentSteps steps) {
        this.events = events;
        this.reactions = reactions;
        this.steps = steps;
    }

    @KafkaListener(topics = OrderEvents.TOPIC, groupId = NAME)
    void on(String message) {
        var event = events.parse(message);
        switch (event.type()) {
            case ORDER_PLACED -> reactions.react(NAME, event, Action.CHARGE, order -> {
                steps.perform(order, Step.CHARGE);
                return PAYMENT_CHARGED;
            });
            case INVENTORY_FAILED, INVENTORY_RELEASED -> reactions.react(NAME, event, Action.REFUND, order -> {
                steps.undo(order, Step.CHARGE);
                return PAYMENT_REFUNDED;
            });
            default -> {
            }
        }
    }
}
