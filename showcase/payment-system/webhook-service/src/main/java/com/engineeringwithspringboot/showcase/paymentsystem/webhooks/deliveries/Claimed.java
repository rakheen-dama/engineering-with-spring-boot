package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.deliveries;

import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.endpoints.SecretBox;

/**
 * A delivery this instance holds the lease on, with all it needs to send it. {@code attempt} is also the claim: each
 * claim counts one up, so only the holder of the newest one may change the delivery.
 */
public record Claimed(long id, int attempt, String eventId, String type, String payload, String traceparent,
                      String endpointId, String url, SecretBox.Sealed secret) {
}
