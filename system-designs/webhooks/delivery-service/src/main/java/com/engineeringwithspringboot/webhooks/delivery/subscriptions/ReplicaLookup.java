package com.engineeringwithspringboot.webhooks.delivery.subscriptions;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 3. Reads this service's own copy, kept by {@link ReplicaListener}. Deliveries go on while
 * subscription-service is down; the price is staleness: a change reaches the copy after the outbox relay and the
 * listener have passed it on (well under a second here), and an endpoint registered a moment before an event may
 * miss that event.
 */
@Component
@ConditionalOnProperty(name = "delivery.subscriptions", havingValue = "replica", matchIfMissing = true)
class ReplicaLookup implements SubscriptionLookup {

    private final Replica replica;

    ReplicaLookup(Replica replica) {
        this.replica = replica;
    }

    @Override
    public List<Endpoint> subscribers(String accountId, String eventType) {
        return replica.subscribers(accountId, eventType);
    }

    @Override
    public Optional<Endpoint> endpoint(UUID id) {
        return replica.find(id);
    }
}
