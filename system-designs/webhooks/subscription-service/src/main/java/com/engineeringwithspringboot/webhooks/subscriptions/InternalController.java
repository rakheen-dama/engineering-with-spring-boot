package com.engineeringwithspringboot.webhooks.subscriptions;

import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service-to-service lookups, not routed by the gateway: what delivery-service's {@code sync-lookup} ❌ calls for
 * every event (episode 3). With the default {@code replica}, nothing calls it.
 */
@RestController
class InternalController {

    private final Endpoints endpoints;

    InternalController(Endpoints endpoints) {
        this.endpoints = endpoints;
    }

    @GetMapping("/internal/subscriptions")
    List<EndpointSnapshot> subscribers(@RequestParam String accountId, @RequestParam String eventType) {
        return endpoints.subscribers(accountId, eventType);
    }

    @GetMapping("/internal/endpoints/{id}")
    EndpointSnapshot endpoint(@PathVariable UUID id) {
        return endpoints.snapshot(id);
    }
}
