package com.engineeringwithspringboot.showcase.webhooks.orders;

import java.time.Instant;
import java.util.UUID;

/** An order of one merchant (account). {@code version} goes up with every change and travels in its events. */
public record Order(UUID id, String accountId, long amountCents, String status, int version, Instant createdAt) {
}
