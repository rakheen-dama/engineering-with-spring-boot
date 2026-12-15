package com.engineeringwithspringboot.webhooks.delivery.subscriptions;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Episode 3: who subscribed to an event, and where an endpoint is. {@code delivery.subscriptions}:
 * {@code sync-lookup} ❌ ({@link SyncLookup}, a call to subscription-service per event) or {@code replica}
 * ({@link ReplicaLookup}, this service's own copy).
 */
public interface SubscriptionLookup {

    /** Active endpoints of this account subscribed to this event type: never another account's. */
    List<Endpoint> subscribers(String accountId, String eventType);

    Optional<Endpoint> endpoint(UUID id);
}
