package com.engineeringwithspringboot.digitalwallet.network;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The processor's API (contracts/payment-network.md). Every create needs an {@code Idempotency-Key}. */
@RestController
class NetworkController {

    record ChargeRequest(long amount, String card, String reference) {
    }

    record PayoutRequest(long amount, String bankAccount, String reference) {
    }

    private final Network network;
    private final NetworkProperties properties;

    NetworkController(Network network, NetworkProperties properties) {
        this.network = network;
        this.properties = properties;
    }

    @PostMapping("/v1/charges")
    ResponseEntity<Object> charge(@RequestHeader("Idempotency-Key") String key, @RequestBody ChargeRequest body) {
        var charge = network.charge(key, body.amount(), body.card(), body.reference());
        return reply(charge);
    }

    @GetMapping("/v1/charges/{id}")
    ResponseEntity<Network.Charge> charge(@PathVariable String id) {
        var charge = network.charge(id);
        return charge == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(charge);
    }

    @GetMapping("/v1/charges")
    List<Network.Charge> charges(@RequestParam String reference) {
        return network.chargesFor(reference);
    }

    @PostMapping("/v1/payouts")
    ResponseEntity<Object> payout(@RequestHeader("Idempotency-Key") String key, @RequestBody PayoutRequest body) {
        var payout = network.payout(key, body.amount(), body.bankAccount(), body.reference());
        return reply(payout);
    }

    @GetMapping("/v1/payouts/{id}")
    ResponseEntity<Network.Payout> payout(@PathVariable String id) {
        var payout = network.payout(id);
        return payout == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(payout);
    }

    @GetMapping("/v1/payouts")
    List<Network.Payout> payouts(@RequestParam String reference) {
        return network.payoutsFor(reference);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<Map<String, Object>> invalid(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("error", Map.of("type", "idempotency_error", "message", e.getMessage())));
    }

    /** The work is done; with the lost-replies fault on, the answer only leaves after every caller has given up. */
    private ResponseEntity<Object> reply(Object created) {
        if (network.loseReply()) {
            try {
                Thread.sleep(properties.lostReplyDelay());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return ResponseEntity.status(HttpStatus.OK).body(created);
    }
}
