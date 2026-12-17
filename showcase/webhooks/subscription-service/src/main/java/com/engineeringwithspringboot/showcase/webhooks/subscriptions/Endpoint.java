package com.engineeringwithspringboot.showcase.webhooks.subscriptions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A webhook endpoint: a URL of one account, the event types it wants, and its status
 * ({@code PENDING_VERIFICATION} until the challenge is echoed, then {@code ACTIVE}; {@code DISABLED} on request).
 * {@code version} goes up with every change, so a copy elsewhere can tell old changes from new.
 *
 * @param previousSecretExpiresAt during an overlapping rotation: until when the previous secret keeps signing
 */
public record Endpoint(UUID id, String accountId, String url, List<String> eventTypes, String status, long version,
                       Instant createdAt, Instant previousSecretExpiresAt) {
}
