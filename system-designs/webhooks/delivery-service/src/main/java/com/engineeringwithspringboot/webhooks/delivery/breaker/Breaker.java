package com.engineeringwithspringboot.webhooks.delivery.breaker;

import java.util.UUID;

/**
 * Episode 6: what an attempt's outcome does to its endpoint's circuit. {@code delivery.breaker}: {@code none} ❌ or
 * {@code per-endpoint}. The circuit's state lives in {@code endpoint_health}, shared by every instance; the workers'
 * claim skips endpoints whose circuit is open and lets one probe through once it may close.
 * Runs inside the transaction that records the attempt.
 */
public interface Breaker {

    void succeeded(UUID endpointId);

    void failed(UUID endpointId);
}
