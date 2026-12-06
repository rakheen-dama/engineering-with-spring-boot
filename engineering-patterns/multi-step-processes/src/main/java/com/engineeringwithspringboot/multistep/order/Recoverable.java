package com.engineeringwithspringboot.multistep.order;

/**
 * A strategy whose progress lives in the orders table, so the recovery poller can
 * carry on an order whose driver died (its lease ran out).
 */
public interface Recoverable {

    void resume(long orderId);
}
