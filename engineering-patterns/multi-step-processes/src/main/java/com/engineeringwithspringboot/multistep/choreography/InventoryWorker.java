package com.engineeringwithspringboot.multistep.choreography;

import static com.engineeringwithspringboot.multistep.choreography.OrderEvent.Type.INVENTORY_FAILED;
import static com.engineeringwithspringboot.multistep.choreography.OrderEvent.Type.INVENTORY_RELEASED;
import static com.engineeringwithspringboot.multistep.choreography.OrderEvent.Type.INVENTORY_RESERVED;

import com.engineeringwithspringboot.multistep.external.PermanentFailure;
import com.engineeringwithspringboot.multistep.order.Step;
import com.engineeringwithspringboot.multistep.steps.IdempotentSteps;
import com.engineeringwithspringboot.multistep.support.Action;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Reserves stock once paid for; gives it back when shipping falls through. */
@Component
public class InventoryWorker {

    private static final String NAME = "inventory-worker";

    private final OrderEvents events;
    private final Reactions reactions;
    private final IdempotentSteps steps;

    public InventoryWorker(OrderEvents events, Reactions reactions, IdempotentSteps steps) {
        this.events = events;
        this.reactions = reactions;
        this.steps = steps;
    }

    @KafkaListener(topics = OrderEvents.TOPIC, groupId = NAME)
    void on(String message) {
        var event = events.parse(message);
        switch (event.type()) {
            case PAYMENT_CHARGED -> reactions.react(NAME, event, Action.RESERVE, order -> {
                try {
                    steps.perform(order, Step.RESERVE);
                    return INVENTORY_RESERVED;
                } catch (PermanentFailure outOfStock) {
                    return INVENTORY_FAILED;
                }
            });
            case LABEL_FAILED -> reactions.react(NAME, event, Action.RELEASE, order -> {
                steps.undo(order, Step.RESERVE);
                return INVENTORY_RELEASED;
            });
            default -> {
            }
        }
    }
}
