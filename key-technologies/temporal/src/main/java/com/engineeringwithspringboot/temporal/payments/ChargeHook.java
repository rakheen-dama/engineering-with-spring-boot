package com.engineeringwithspringboot.temporal.payments;

/**
 * Test seam: called after a charge is committed, before the activity reports back. The test bean
 * stalls the first attempt past its timeout, like a network blip after the money moved.
 * No production implementation.
 */
public interface ChargeHook {

    void afterCommit(String orderId, int attempt);
}
