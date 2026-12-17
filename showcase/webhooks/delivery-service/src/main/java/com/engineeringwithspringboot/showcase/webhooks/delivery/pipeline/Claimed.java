package com.engineeringwithspringboot.showcase.webhooks.delivery.pipeline;

import java.util.UUID;

/**
 * A delivery a worker holds the lease on. {@code attempt}: the number of this attempt
 * (the retry budget, reset by a replay). {@code claim}: which claim this is, never reset; only the current claim may
 * change the delivery. {@code leaseExpired}: claimed again because the previous attempt's lease ran out (its worker
 * stopped, or never recorded it), so the endpoint may have received this event already.
 */
public record Claimed(long id, String eventId, UUID endpointId, String accountId, int attempt, long claim,
                      String traceparent, boolean leaseExpired) {
}
