package com.engineeringwithspringboot.multistep.loyalty;

import io.temporal.activity.ActivityInterface;

@ActivityInterface
public interface LoyaltyActivities {

    /** Credits the order's points once, however often it's retried. Returns the new balance. */
    long award(String customerId, long orderId, long amountCents);

    void changeTier(String customerId, Tier tier);

    /** A year without an order: the balance goes back to zero. */
    void expirePoints(String customerId);
}
