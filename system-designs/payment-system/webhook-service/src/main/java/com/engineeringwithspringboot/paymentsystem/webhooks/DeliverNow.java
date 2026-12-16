package com.engineeringwithspringboot.paymentsystem.webhooks;

import java.time.InstantSource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Episode 9's ❌ in-request option: payment-service calls this from inside a charge, and it posts to the merchant
 * right away, once, storing nothing. If the merchant's server is down, the 502 goes back to payment-service, which
 * can only log it: no one will try again.
 */
@RestController
class DeliverNow {

    record Notification(String merchantId, JsonNode paymentIntent) {
    }

    private final Endpoints endpoints;
    private final Sender sender;
    private final JsonMapper json;
    private final InstantSource clock;

    DeliverNow(Endpoints endpoints, Sender sender, JsonMapper json, InstantSource clock) {
        this.endpoints = endpoints;
        this.sender = sender;
        this.json = json;
        this.clock = clock;
    }

    @PostMapping("/internal/deliver-now")
    ResponseEntity<Void> deliver(@RequestBody Notification notification) {
        var intent = notification.paymentIntent();
        var type = Events.type(Events.text(intent, "status"), Events.text(intent, "lastError"));
        if (type == null) {
            return ResponseEntity.noContent().build();
        }
        var now = clock.instant();
        var event = Events.of(json, type, intent, Events.text(intent, "status") + "@" + Events.text(intent, "updatedAt"), now);
        boolean failed = false;
        for (var endpoint : endpoints.forMerchant(notification.merchantId())) {
            try {
                sender.send(endpoint.url(), endpoint.secret(), event.id(), event.payload());
            } catch (RuntimeException e) {
                failed = true;
            }
        }
        return failed ? ResponseEntity.status(502).build() : ResponseEntity.noContent().build();
    }
}
