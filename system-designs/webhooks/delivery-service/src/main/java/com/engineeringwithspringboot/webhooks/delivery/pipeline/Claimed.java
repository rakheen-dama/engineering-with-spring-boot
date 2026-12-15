package com.engineeringwithspringboot.webhooks.delivery.pipeline;

import java.util.UUID;

/**
 * A delivery a worker (or the inline consumer) holds the lease on. {@code attempt}: the number of this attempt
 * (the retry budget, reset by a replay). {@code claim}: which claim this is, never reset; only the current claim may
 * change the delivery.
 */
public record Claimed(long id, String eventId, UUID endpointId, String accountId, int attempt, long claim,
                      String traceparent) {
}
