package com.engineeringwithspringboot.multistep.dbos;

import com.engineeringwithspringboot.multistep.order.OrderStatus;

/** Episode 10: the order workflow again, this time run by DBOS. */
public interface DbosOrderWorkflow {

    /** The topic the warehouse's pick is sent on. */
    String PICKED = "picked";

    OrderStatus fulfil(long orderId, boolean pickRequired, long pickDeadlineMillis);
}
