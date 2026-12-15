package com.engineeringwithspringboot.webhooks.delivery.pipeline;

import java.util.UUID;

/** A delivery a worker (or the inline consumer) holds the lease on. {@code attempt}: the number of this attempt. */
public record Claimed(long id, String eventId, UUID endpointId, String accountId, int attempt, String traceparent) {
}
