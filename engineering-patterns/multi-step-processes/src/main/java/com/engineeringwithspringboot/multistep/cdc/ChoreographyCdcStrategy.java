package com.engineeringwithspringboot.multistep.cdc;

import static com.engineeringwithspringboot.multistep.support.FailureInjector.Moment.STEP_RECORDED;

import com.engineeringwithspringboot.multistep.choreography.EventPublisher;
import com.engineeringwithspringboot.multistep.choreography.Inbox;
import com.engineeringwithspringboot.multistep.choreography.OrderEvent;
import com.engineeringwithspringboot.multistep.order.FulfillmentStrategy;
import com.engineeringwithspringboot.multistep.order.OrderStore;
import com.engineeringwithspringboot.multistep.order.Recoverable;
import com.engineeringwithspringboot.multistep.support.Action;
import com.engineeringwithspringboot.multistep.support.FailureInjector;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Episode 11: episode 6's choreography with the same workers and the same
 * transactional outbox, but nothing polls it. {@link CdcRelay} reads the outbox inserts
 * from Postgres's write-ahead log and publishes them. That removes a query every 100 ms,
 * a {@code published_at} update per event, and up to one polling interval of delay per hop.
 */
@Component("choreography-cdc")
public class ChoreographyCdcStrategy implements FulfillmentStrategy, Recoverable, EventPublisher {

    private final CdcOutbox outbox;
    private final Inbox inbox;
    private final OrderStore store;
    private final TransactionTemplate transaction;
    private final FailureInjector failures;

    public ChoreographyCdcStrategy(CdcOutbox outbox, Inbox inbox, OrderStore store, TransactionTemplate transaction,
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
            failures.maybeCrash(event.orderId(), action, STEP_RECORDED);   // harmless: the event is in the WAL
        }
    }
}
