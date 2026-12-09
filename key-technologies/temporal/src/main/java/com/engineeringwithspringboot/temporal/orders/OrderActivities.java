package com.engineeringwithspringboot.temporal.orders;

import io.temporal.activity.ActivityInterface;

/** The steps that touch the outside world. Temporal records each result in the event history. */
@ActivityInterface
public interface OrderActivities {

    void charge(String orderId, long amountCents);

    void reserve(String orderId, String sku);

    String ship(String orderId);
}
