package com.engineeringwithspringboot.digitalwallet.funding.webhook;

import com.engineeringwithspringboot.digitalwallet.funding.cashout.Payouts;
import com.engineeringwithspringboot.digitalwallet.funding.topup.TopUps;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The network's events, through the gateway's {@code /webhooks/payments}. The signature is checked against the raw
 * body before anything is read from it. Objects are found by their {@code reference}, our own id, which the network
 * echoes: an event can arrive before this service has recorded the network's id (a slow reply). Anything that fails
 * is answered with a 5xx, and the network delivers the event again.
 */
@RestController
class WebhookController {

    private static final Logger log = LoggerFactory.getLogger(WebhookController.class);

    private final Signature signature;
    private final EventDedupe dedupe;
    private final TopUps topUps;
    private final Payouts payouts;
    private final JsonMapper json;

    WebhookController(Signature signature, EventDedupe dedupe, TopUps topUps, Payouts payouts, JsonMapper json) {
        this.signature = signature;
        this.dedupe = dedupe;
        this.topUps = topUps;
        this.payouts = payouts;
        this.json = json;
    }

    @PostMapping("/webhooks/payments")
    ResponseEntity<Void> receive(@RequestHeader(value = "Network-Signature", required = false) String header,
                                 @RequestBody String body) {
        if (!signature.valid(header, body)) {
            return ResponseEntity.badRequest().build();
        }
        var event = json.readTree(body);
        var eventId = event.path("id").asString();
        var type = event.path("type").asString();
        var object = event.path("data").path("object");
        if (dedupe.handledBefore(eventId)) {
            return ResponseEntity.ok().build();
        }
        var reference = UUID.fromString(object.path("reference").asString());
        switch (type) {
            case "charge.succeeded", "charge.failed" -> topUps.find(reference).ifPresentOrElse(topUp -> {
                topUps.adoptCharge(topUp, object.path("id").asString());
                if (type.equals("charge.succeeded")) {
                    topUps.credit(topUp, dedupe.creditKey(eventId, topUp));
                } else if (object.path("id").asString().equals(topUps.find(reference).orElseThrow().chargeId())) {
                    topUps.fail(topUp);
                }
            }, () -> log.warn("{} for unknown top-up {}", type, reference));
            case "payout.paid" -> payouts.find(reference).ifPresent(payouts::settle);
            case "payout.failed" -> payouts.find(reference).ifPresent(payouts::reverse);
            default -> log.info("ignoring {}", type);
        }
        dedupe.handled(eventId, type, object.path("id").asString());
        return ResponseEntity.ok().build();
    }
}
