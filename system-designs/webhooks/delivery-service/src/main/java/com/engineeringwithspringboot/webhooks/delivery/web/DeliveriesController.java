package com.engineeringwithspringboot.webhooks.delivery.web;

import com.engineeringwithspringboot.webhooks.delivery.pipeline.Deliveries;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The merchant's delivery log and dead-letter replay, through the gateway (as GitHub and Stripe show every attempt
 * with its status and response). Spec: {@code contracts/openapi/delivery-service.yaml}.
 */
@RestController
@RequestMapping("/accounts/{accountId}/deliveries")
class DeliveriesController {

    private final Deliveries deliveries;

    DeliveriesController(Deliveries deliveries) {
        this.deliveries = deliveries;
    }

    @GetMapping
    List<Deliveries.View> list(@PathVariable String accountId, @RequestParam(required = false) UUID endpointId) {
        return deliveries.list(accountId, endpointId);
    }

    @PostMapping("/{id}/replay")
    ResponseEntity<Void> replay(@PathVariable String accountId, @PathVariable long id) {
        return deliveries.replay(accountId, id)
                ? ResponseEntity.accepted().build()
                : ResponseEntity.status(HttpStatus.CONFLICT).build();
    }
}
