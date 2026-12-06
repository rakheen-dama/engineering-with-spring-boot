package com.engineeringwithspringboot.multistep.choreography;

import static com.engineeringwithspringboot.multistep.choreography.OrderEvent.Type.LABEL_CREATED;
import static com.engineeringwithspringboot.multistep.choreography.OrderEvent.Type.LABEL_FAILED;

import com.engineeringwithspringboot.multistep.external.PermanentFailure;
import com.engineeringwithspringboot.multistep.order.Step;
import com.engineeringwithspringboot.multistep.steps.IdempotentSteps;
import com.engineeringwithspringboot.multistep.support.Action;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Buys a shipping label once stock is reserved. A courier outage throws, so Kafka redelivers and we try again. */
@Component
public class ShippingWorker {

    private static final String NAME = "shipping-worker";

    private final OrderEvents events;
    private final Reactions reactions;
    private final IdempotentSteps steps;

    public ShippingWorker(OrderEvents events, Reactions reactions, IdempotentSteps steps) {
        this.events = events;
        this.reactions = reactions;
        this.steps = steps;
    }

    @KafkaListener(topics = OrderEvents.TOPIC, groupId = NAME)
    void on(String message) {
        var event = events.parse(message);
        if (event.type() == OrderEvent.Type.INVENTORY_RESERVED) {
            reactions.react(NAME, event, Action.LABEL, order -> {
                try {
                    steps.perform(order, Step.LABEL);
                    return LABEL_CREATED;
                } catch (PermanentFailure refused) {
                    return LABEL_FAILED;
                }
            });
        }
    }
}
