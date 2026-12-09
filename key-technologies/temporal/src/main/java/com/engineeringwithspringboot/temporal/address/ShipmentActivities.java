package com.engineeringwithspringboot.temporal.address;

import io.temporal.activity.ActivityInterface;

@ActivityInterface
public interface ShipmentActivities {

    void ship(String orderId, String address);
}
