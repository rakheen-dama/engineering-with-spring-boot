package com.engineeringwithspringboot.multistep.choreography;

import static com.engineeringwithspringboot.multistep.choreography.OrderEvent.Type.CONFIRMATION_SENT;

import com.engineeringwithspringboot.multistep.order.Step;
import com.engineeringwithspringboot.multistep.steps.IdempotentSteps;
import com.engineeringwithspringboot.multistep.support.Action;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Sends the confirmation once a label exists. */
@Component
public class EmailWorker {

    private static final String NAME = "email-worker";

    private final OrderEvents events;
    private final Reactions reactions;
    private final IdempotentSteps steps;

    public EmailWorker(OrderEvents events, Reactions reactions, IdempotentSteps steps) {
        this.events = events;
        this.reactions = reactions;
        this.steps = steps;
    }

    @KafkaListener(topics = OrderEvents.TOPIC, groupId = NAME)
    void on(String message) {
        var event = events.parse(message);
        if (event.type() == OrderEvent.Type.LABEL_CREATED) {
            reactions.react(NAME, event, Action.EMAIL, order -> {
                steps.perform(order, Step.EMAIL);
                return CONFIRMATION_SENT;
            });
        }
    }
}
