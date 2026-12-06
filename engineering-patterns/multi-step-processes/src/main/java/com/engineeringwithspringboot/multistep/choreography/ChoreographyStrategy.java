package com.engineeringwithspringboot.multistep.choreography;

import static com.engineeringwithspringboot.multistep.support.FailureInjector.Moment.STEP_RECORDED;

import com.engineeringwithspringboot.multistep.order.FulfillmentStrategy;
import com.engineeringwithspringboot.multistep.order.OrderStore;
import com.engineeringwithspringboot.multistep.order.Recoverable;
import com.engineeringwithspringboot.multistep.order.OrderStore;
import com.engineeringwithspringboot.multistep.order.Recoverable;
import com.engineeringwithspringboot.multistep.support.Action;
import com.engineeringwithspringboot.multistep.support.FailureInjector;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Episode 6, fixed with a transactional outbox: the "handled" mark and the next
 * event are written in ONE Postgres transaction. Either both exist or neither does.
 * {@link OutboxRelay} publishes outbox rows to Kafka afterwards, retrying until the
 * broker acknowledges. It may publish a row twice; the workers' inbox absorbs that.
 *
 * <p>The very first hop is covered by the order's lease: {@code ORDER_PLACED} and
 * "handed off" commit together, so if we die before that, the recovery poller retries it.
 */
@Component("choreography")
public class ChoreographyStrategy implements FulfillmentStrategy, Recoverable, EventPublisher {

    private final Outbox outbox;
    private final Inbox inbox;
    private final OrderStore store;
    private final TransactionTemplate transaction;
    private final FailureInjector failures;

    public ChoreographyStrategy(Outbox outbox, Inbox inbox, OrderStore store, TransactionTemplate transaction,
                                FailureInjector failures) {
        this.outbox = outbox;
        this.inbox = inbox;
        this.store = store;
        this.transaction = transaction;
        this.failures = failures;
    }

    @Override
    public void start(long orderId) {
        transaction.executeWithoutResult(status -> {
            outbox.add(OrderEvent.of(orderId, OrderEvent.Type.ORDER_PLACED));
            store.handedOff(orderId);
        });
    }

    /** Only reached if the hand-off never committed. */
    @Override
    public void resume(long orderId) {
        start(orderId);
    }

    @Override
    public void handled(String worker, OrderEvent event, @Nullable Action action, OrderEvent.@Nullable Type next) {
        transaction.executeWithoutResult(status -> {
            inbox.markHandled(worker, event.eventId());
            if (next != null) {
                outbox.add(OrderEvent.of(event.orderId(), next));
            }
        });
        if (action != null) {
            failures.maybeCrash(event.orderId(), action, STEP_RECORDED);   // harmless now: the event is in the outbox
        }
    }
}
