package com.engineeringwithspringboot.webhooks.systemtests.support;

import com.engineeringwithspringboot.webhooks.orders.OrderEvent;
import com.engineeringwithspringboot.webhooks.orders.publish.CommitHook;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Episode 2's seam in orders-service: the next {@code n} orders "crash" right after their transaction commits.
 * Throwing there is what a kill -9 at that instant leaves behind: the order is in the database, and nothing that
 * was to happen after the commit happens.
 */
public final class CrashAfterCommit implements CommitHook {

    private final AtomicInteger armed = new AtomicInteger();

    public void next(int n) {
        armed.set(n);
    }

    @Override
    public void afterCommit(OrderEvent event) {
        if (armed.getAndDecrement() > 0) {
            throw new IllegalStateException("simulated crash after committing " + event.data().orderId());
        }
    }
}
