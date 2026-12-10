package com.engineeringwithspringboot.cdc.shipping;

/**
 * Test-only seam: called after a consumer has queued its email, before Kafka records that the change was
 * consumed. Throwing here is the process dying in that gap, so the same change is delivered again.
 */
public interface DeliveryHook {

    void afterHandled(String consumer, long orderId);
}
