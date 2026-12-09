package com.engineeringwithspringboot.temporal.holds;

import io.temporal.activity.ActivityInterface;
import java.time.Duration;

@ActivityInterface
public interface HoldActivities {

    void reserve(String holdId);

    void confirm(String holdId);

    void release(String holdId);

    /** Used only by {@link ActivityHold}: blocks until the hold is paid or {@code holdFor} has passed. */
    boolean waitForPayment(String holdId, Duration holdFor);
}
