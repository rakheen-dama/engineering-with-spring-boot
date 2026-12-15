package com.engineeringwithspringboot.webhooks.delivery.subscriptions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * An endpoint as this service knows it: from its replica, or from subscription-service ({@code sync-lookup}).
 * Its own record of the snapshot (spec: {@code contracts/events/endpoint-snapshot.schema.json}), not a shared class.
 */
public record Endpoint(UUID id, String accountId, String url, List<String> eventTypes, String status, long version,
                       List<Secret> secrets) {

    public record Secret(String value, Instant expiresAt) {
    }

    /** The secrets that sign at {@code now}, newest first: expiry is data in the copy, checked by this clock. */
    public List<String> signingSecrets(Instant now) {
        return secrets.stream().filter(s -> s.expiresAt() == null || s.expiresAt().isAfter(now))
                .map(Secret::value).toList();
    }

    public boolean active() {
        return "ACTIVE".equals(status);
    }
}
