package com.engineeringwithspringboot.temporal.deploys;

import io.temporal.activity.ActivityInterface;

@ActivityInterface
public interface FulfilmentActivities {

    void fraudCheck(String orderId);

    void reserve(String orderId);

    void send(String orderId);
}
