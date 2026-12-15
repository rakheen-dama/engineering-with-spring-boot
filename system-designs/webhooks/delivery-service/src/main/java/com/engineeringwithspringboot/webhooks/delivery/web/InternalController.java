package com.engineeringwithspringboot.webhooks.delivery.web;

import com.engineeringwithspringboot.webhooks.delivery.subscriptions.Endpoint;
import com.engineeringwithspringboot.webhooks.delivery.subscriptions.Replica;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Not routed by the gateway: what this service's copy of an endpoint says now (version, status), for operators. */
@RestController
class InternalController {

    private final Replica replica;

    InternalController(Replica replica) {
        this.replica = replica;
    }

    @GetMapping("/internal/replica/{endpointId}")
    ResponseEntity<Endpoint> replica(@PathVariable UUID endpointId) {
        return ResponseEntity.of(replica.find(endpointId));
    }
}
