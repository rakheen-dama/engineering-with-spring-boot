package com.engineeringwithspringboot.webhooks.orders.publish;

import com.engineeringwithspringboot.webhooks.orders.OrderEvent;

/**
 * Episode 2: how an order's event leaves this service. Chosen by {@code orders.publish}:
 * {@code dual-write} ❌ ({@link DualWritePublisher}) or {@code outbox} ({@link OutboxPublisher}).
 */
public interface EventPublisher {

    /** Called inside the transaction that changed the order. */
    void inTransaction(OrderEvent event, String payload);

    /** Called once that transaction has committed. */
    void afterCommit(OrderEvent event, String payload);
}
