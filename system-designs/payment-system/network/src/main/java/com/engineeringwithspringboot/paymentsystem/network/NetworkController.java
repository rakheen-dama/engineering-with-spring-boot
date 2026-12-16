package com.engineeringwithspringboot.paymentsystem.network;

import com.engineeringwithspringboot.paymentsystem.network.Network.AuthorizationRequest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * What an acquirer's connection to the network offers, as JSON instead of ISO 8583: authorize, inquire by reference,
 * reverse, and fetch a day's settlement file.
 */
@RestController
class NetworkController {

    private final Network network;
    private final Faults faults;
    private final NetworkProperties properties;

    NetworkController(Network network, Faults faults, NetworkProperties properties) {
        this.network = network;
        this.faults = faults;
        this.properties = properties;
    }

    @PostMapping("/authorizations")
    ResponseEntity<Authorization> authorize(@RequestBody AuthorizationRequest request) throws InterruptedException {
        var latency = faults.conditions().latencyMillis();
        if (latency > 0) {
            Thread.sleep(latency);
        }
        var fault = faults.take();
        if (fault == Faults.Mode.LOST_REQUEST) {
            Thread.sleep(properties.lostResponseDelay());          // never reached the issuer: nothing recorded
            return ResponseEntity.status(504).build();
        }
        if (fault == Faults.Mode.HOLD) {
            faults.hold(properties.holdMax());
        }
        var authorization = network.authorize(request);
        if (fault == Faults.Mode.LOST_RESPONSE) {
            Thread.sleep(properties.lostResponseDelay());          // decided and recorded; the answer is "lost"
        }
        return ResponseEntity.ok(authorization);
    }

    /** Status inquiry: what the network knows under our reference. 404: it never received the request. */
    @GetMapping("/authorizations/{reference}")
    ResponseEntity<Authorization> inquire(@PathVariable String reference) {
        return ResponseEntity.of(network.find(reference));
    }

    record Reversal(String reference) {
    }

    /** A reversal for a reference the network never received is a 404: there was nothing to void. */
    @PostMapping("/reversals")
    ResponseEntity<Authorization> reverse(@RequestBody Reversal reversal) {
        return ResponseEntity.of(network.reverse(reversal.reference()));
    }

    /**
     * The settlement file for a day: every approval that will move money, as the network's authoritative record.
     * {@code cutoff} is how far it reaches: the end of the day, or now for a day not yet over.
     */
    record SettlementFile(LocalDate date, Instant cutoff, List<Authorization> lines) {
    }

    @GetMapping("/settlement-files/{date}")
    SettlementFile settlement(@PathVariable LocalDate date) {
        var now = network.now();
        var end = date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        var lines = network.settling(date);
        return new SettlementFile(date, now.isBefore(end) ? now : end, lines);
    }
}
