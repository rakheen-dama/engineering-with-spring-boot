package com.engineeringwithspringboot.temporal.sticky;

import io.temporal.activity.ActivityInterface;

@ActivityInterface
public interface StepActivities {

    int step(int i);
}
