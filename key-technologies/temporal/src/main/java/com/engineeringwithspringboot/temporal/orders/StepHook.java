package com.engineeringwithspringboot.temporal.orders;

/**
 * Test seam: called at the start of every episode-1 activity. Implemented only by a test bean,
 * which uses it to hold an activity while the worker is killed. No production implementation.
 */
public interface StepHook {

    void before(String orderId, String step);
}
