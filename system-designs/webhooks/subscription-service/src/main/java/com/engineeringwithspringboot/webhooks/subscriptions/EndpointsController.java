package com.engineeringwithspringboot.webhooks.subscriptions;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The merchant's endpoint API, through the gateway. Spec: {@code contracts/openapi/subscription-service.yaml}. */
@RestController
@RequestMapping("/accounts/{accountId}/endpoints")
class EndpointsController {

    record NewEndpoint(String url, List<String> eventTypes) {
    }

    private final Endpoints endpoints;

    EndpointsController(Endpoints endpoints) {
        this.endpoints = endpoints;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Endpoints.Registration register(@PathVariable String accountId, @RequestBody NewEndpoint body) {
        if (body.url() == null || body.eventTypes() == null || body.eventTypes().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "url and eventTypes are required");
        }
        return endpoints.register(accountId, body.url(), body.eventTypes());
    }

    @GetMapping
    List<Endpoint> list(@PathVariable String accountId) {
        return endpoints.list(accountId);
    }

    @GetMapping("/{id}")
    Endpoint get(@PathVariable String accountId, @PathVariable UUID id) {
        return endpoints.find(accountId, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @PostMapping("/{id}/verify")
    Endpoints.Registration verify(@PathVariable String accountId, @PathVariable UUID id) {
        return endpoints.verify(accountId, id);
    }

    @PostMapping("/{id}/disable")
    Endpoint disable(@PathVariable String accountId, @PathVariable UUID id) {
        return endpoints.disable(accountId, id);
    }

    @PostMapping("/{id}/rotate-secret")
    Endpoints.Rotation rotate(@PathVariable String accountId, @PathVariable UUID id) {
        return endpoints.rotate(accountId, id);
    }
}
