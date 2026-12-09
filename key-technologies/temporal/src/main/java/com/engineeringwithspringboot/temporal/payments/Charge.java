package com.engineeringwithspringboot.temporal.payments;

import io.temporal.activity.ActivityInterface;

@ActivityInterface
public interface Charge {

    void charge(String orderId, long amountCents);
}
