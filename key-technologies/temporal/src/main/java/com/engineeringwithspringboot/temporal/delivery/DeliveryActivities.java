package com.engineeringwithspringboot.temporal.delivery;

import io.temporal.activity.ActivityInterface;

@ActivityInterface
public interface DeliveryActivities {

    /** Asks the carrier's API whether the parcel has arrived. */
    boolean isDelivered(String orderId);

    void requestReview(String orderId);
}
