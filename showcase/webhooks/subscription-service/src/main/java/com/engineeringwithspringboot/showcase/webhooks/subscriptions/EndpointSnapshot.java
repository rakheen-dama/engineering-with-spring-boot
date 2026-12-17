package com.engineeringwithspringboot.showcase.webhooks.subscriptions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * An endpoint as published on {@code webhook.subscriptions} (key: endpoint id; the topic is compacted, so the
 * latest snapshot of every endpoint is kept) and as returned by the internal lookup. It carries the signing
 * secrets with their expiry, so delivery-service drops an expired secret by its own clock, without another event.
 * Spec: {@code contracts/events/endpoint-snapshot.schema.json}.
 */
public record EndpointSnapshot(UUID id, String accountId, String url, List<String> eventTypes, String status,
                               long version, List<Secret> secrets) {

    /** @param expiresAt null while the secret is current */
    public record Secret(String value, Instant expiresAt) {
    }
}
