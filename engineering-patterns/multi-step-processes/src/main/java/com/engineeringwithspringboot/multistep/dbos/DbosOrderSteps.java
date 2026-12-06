package com.engineeringwithspringboot.multistep.dbos;

import com.engineeringwithspringboot.multistep.order.OrderStatus;

/**
 * The steps the DBOS workflow runs. Forward steps return {@code false} for "failed for
 * good" instead of throwing: DBOS stores each step's result in Postgres and hands it
 * back on recovery, and a plain boolean survives that trip unchanged. A thrown
 * exception's type might not.
 */
public interface DbosOrderSteps {

    boolean charge(long orderId);

    boolean screenForFraud(long orderId);

    boolean reserve(long orderId);

    boolean createLabel(long orderId);

    boolean sendConfirmation(long orderId);

    void refund(long orderId);

    void release(long orderId);

    void voidLabel(long orderId);

    void markAwaitingPick(long orderId);

    void finish(long orderId, OrderStatus status);
}
