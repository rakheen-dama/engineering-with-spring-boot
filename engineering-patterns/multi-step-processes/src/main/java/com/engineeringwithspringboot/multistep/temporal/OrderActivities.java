package com.engineeringwithspringboot.multistep.temporal;

import com.engineeringwithspringboot.multistep.order.OrderStatus;
import io.temporal.activity.ActivityInterface;

/**
 * The steps that touch the outside world. Temporal may run any of them more than
 * once (it retries an attempt whose result it never heard about), so each must be
 * idempotent: they are episode 3's steps.
 */
@ActivityInterface
public interface OrderActivities {

    void charge(long orderId);

    /** Episode 8: added while orders were already running. */
    void screenForFraud(long orderId);

    void reserve(long orderId);

    void createLabel(long orderId);

    void sendConfirmation(long orderId);

    void refund(long orderId);

    void release(long orderId);

    void voidLabel(long orderId);

    /** Episode 9: tell the customer's loyalty workflow (signal-with-start). */
    void creditLoyalty(long orderId);

    void markAwaitingPick(long orderId);

    void finish(long orderId, OrderStatus status);
}
