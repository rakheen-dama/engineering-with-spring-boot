package com.engineeringwithspringboot.multistep.choreography;

import static com.engineeringwithspringboot.multistep.support.FailureInjector.Moment.STEP_RECORDED;

import com.engineeringwithspringboot.multistep.order.FulfillmentStrategy;
import com.engineeringwithspringboot.multistep.support.Action;
import com.engineeringwithspringboot.multistep.support.FailureInjector;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Episode 6, the obvious version: a worker commits "handled" to Postgres, then
 * publishes the next event to Kafka. Two systems, two writes, no transaction across them.
 *
 * <p>Die between the commit and the publish and the next event never exists. When Kafka
 * redelivers the event, the inbox says it was handled, so nobody publishes it. The order
 * stops dead, charged.
 */
@Component("choreography-dual-write")
public class ChoreographyDualWriteStrategy implements FulfillmentStrategy, EventPublisher {

    private final OrderEvents events;
    private final Inbox inbox;
    private final TransactionTemplate transaction;
    private final FailureInjector failures;

    public ChoreographyDualWriteStrategy(OrderEvents events, Inbox inbox, TransactionTemplate transaction,
                                         FailureInjector failures) {
        this.events = events;
        this.inbox = inbox;
        this.transaction = transaction;
        this.failures = failures;
    }

    @Override
    public void start(long orderId) {
        events.send(OrderEvent.of(orderId, OrderEvent.Type.ORDER_PLACED));
    }

    @Override
    public void handled(String worker, OrderEvent event, @Nullable Action action, OrderEvent.@Nullable Type next) {
        transaction.executeWithoutResult(status -> inbox.markHandled(worker, event.eventId()));   // write 1: Postgres
        if (action != null) {
            failures.maybeCrash(event.orderId(), action, STEP_RECORDED);
        }
        if (next != null) {
            events.send(OrderEvent.of(event.orderId(), next));                                  // write 2: Kafka
        }
    }
}
