package com.engineeringwithspringboot.showcase.webhooks.subscriptions;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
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

/** The merchant's endpoints, reached through the gateway at {@code /api/accounts/{accountId}/endpoints}. */
@RestController
@RequestMapping("/accounts/{accountId}/endpoints")
class EndpointsController {

    static final String ACCOUNT = "acct_[a-z0-9_]{1,40}";
    static final String EVENT_TYPE = "order\\.(created|paid|shipped)";

    record NewEndpoint(@NotBlank @Size(max = 2048) String url,
                       @NotEmpty @Size(max = 10) List<@Pattern(regexp = EVENT_TYPE) String> eventTypes) {
    }

    private final Endpoints endpoints;

    EndpointsController(Endpoints endpoints) {
        this.endpoints = endpoints;
    }

    @Operation(summary = "Register an endpoint",
            description = "Checks the URL (http(s), not an internal address), sends the challenge, and returns the "
                    + "signing secret once. An endpoint that doesn't echo the challenge stays PENDING_VERIFICATION.")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Endpoints.Registration register(@PathVariable @Pattern(regexp = ACCOUNT) String accountId,
                                    @Valid @RequestBody NewEndpoint body) {
        return endpoints.register(accountId, body.url().trim(), body.eventTypes().stream().distinct().toList());
    }

    @GetMapping
    List<Endpoint> list(@PathVariable @Pattern(regexp = ACCOUNT) String accountId) {
        return endpoints.list(accountId);
    }

    @GetMapping("/{id}")
    Endpoint get(@PathVariable @Pattern(regexp = ACCOUNT) String accountId, @PathVariable UUID id) {
        return endpoints.find(accountId, id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no such endpoint"));
    }

    @Operation(summary = "Send the challenge again; a pending endpoint that echoes it becomes active")
    @PostMapping("/{id}/verify")
    Endpoints.Registration verify(@PathVariable @Pattern(regexp = ACCOUNT) String accountId, @PathVariable UUID id) {
        return endpoints.verify(accountId, id);
    }

    @Operation(summary = "Stop sending to this endpoint")
    @PostMapping("/{id}/disable")
    Endpoint disable(@PathVariable @Pattern(regexp = ACCOUNT) String accountId, @PathVariable UUID id) {
        return endpoints.disable(accountId, id);
    }

    @Operation(summary = "Rotate the signing secret",
            description = "Returns the new secret once. The previous one keeps signing for the overlap (24 h).")
    @PostMapping("/{id}/rotate-secret")
    Endpoints.Rotation rotate(@PathVariable @Pattern(regexp = ACCOUNT) String accountId, @PathVariable UUID id) {
        return endpoints.rotate(accountId, id);
    }
}
