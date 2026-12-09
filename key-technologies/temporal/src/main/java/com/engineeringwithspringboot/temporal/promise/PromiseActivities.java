package com.engineeringwithspringboot.temporal.promise;

import io.temporal.activity.ActivityInterface;

@ActivityInterface
public interface PromiseActivities {

    void apologise(String orderId);

    void dispatch(String orderId);

    void confirmDelivered(String orderId);
}
