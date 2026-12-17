package com.engineeringwithspringboot.showcase.webhooks.delivery.web;

import com.engineeringwithspringboot.showcase.webhooks.delivery.pipeline.Deliveries;
import com.engineeringwithspringboot.showcase.webhooks.delivery.pipeline.DeliveryViews;
import com.engineeringwithspringboot.showcase.webhooks.delivery.pipeline.EndpointHealth;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * The merchant's delivery log, dead-letter replay and endpoint health, through the gateway at
 * {@code /api/accounts/{accountId}/deliveries} and {@code /api/accounts/{accountId}/endpoint-health} (as GitHub and
 * Stripe show every attempt with its status and response).
 */
@RestController
class DeliveriesController {

    static final String ACCOUNT = "acct_[a-z0-9_]{1,40}";
    private static final Set<String> STATUSES = Set.of("PENDING", "IN_FLIGHT", "DELIVERED", "DEAD", "CANCELLED");

    private final Deliveries deliveries;
    private final EndpointHealth health;

    DeliveriesController(Deliveries deliveries, EndpointHealth health) {
        this.deliveries = deliveries;
        this.health = health;
    }

    @Operation(summary = "The delivery log, newest first",
            description = "Keyset pages: pass nextBefore as before for the next page. Filters: endpointId, "
                    + "status (comma-separated), subject (the order id), eventType.")
    @GetMapping("/accounts/{accountId}/deliveries")
    DeliveryViews.Page list(@PathVariable @Pattern(regexp = ACCOUNT) String accountId,
                            @RequestParam(required = false) Long before,
                            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit,
                            @RequestParam(required = false) UUID endpointId,
                            @RequestParam(required = false) List<String> status,
                            @RequestParam(required = false) @Pattern(regexp = "[0-9a-f-]{36}") String subject,
                            @RequestParam(required = false) @Pattern(regexp = "order\\.(created|paid|shipped)")
                            String eventType) {
        var statuses = status == null ? null : status.stream().map(String::trim).map(String::toUpperCase).toList();
        if (statuses != null && !STATUSES.containsAll(statuses)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "status must be among " + STATUSES);
        }
        return deliveries.page(accountId, new DeliveryViews.Filter(endpointId, statuses, subject, eventType), before,
                limit);
    }

    @Operation(summary = "One delivery: its event, every attempt, and the timeline with gaps made explicit")
    @GetMapping("/accounts/{accountId}/deliveries/{id}")
    DeliveryViews.Detail get(@PathVariable @Pattern(regexp = ACCOUNT) String accountId, @PathVariable long id) {
        return deliveries.detail(accountId, id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no such delivery"));
    }

    @Operation(summary = "Replay a dead or cancelled delivery from attempt 1",
            description = "202 when replayed; 409 when the delivery is not finished, or its endpoint answered 410.")
    @PostMapping("/accounts/{accountId}/deliveries/{id}/replay")
    ResponseEntity<Map<String, String>> replay(@PathVariable @Pattern(regexp = ACCOUNT) String accountId,
                                               @PathVariable long id) {
        return switch (deliveries.replay(accountId, id)) {
            case REPLAYED -> ResponseEntity.accepted().body(Map.of("status", "PENDING",
                    "note", "replayed: the retry budget starts again at attempt 1"));
            case NOT_FOUND -> throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no such delivery");
            case NOT_FINISHED -> throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "only dead or cancelled deliveries can be replayed");
            case ENDPOINT_GONE -> throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "the endpoint answered 410 Gone: it asked to receive nothing more");
        };
    }

    @Operation(summary = "Delivery-side health of the account's endpoints",
            description = "Circuit breaker state, gone (410), and the version of delivery-service's copy of each "
                    + "endpoint (compare with subscription-service's to see the copy's lag).")
    @GetMapping("/accounts/{accountId}/endpoint-health")
    List<EndpointHealth.View> health(@PathVariable @Pattern(regexp = ACCOUNT) String accountId) {
        return health.list(accountId);
    }
}
