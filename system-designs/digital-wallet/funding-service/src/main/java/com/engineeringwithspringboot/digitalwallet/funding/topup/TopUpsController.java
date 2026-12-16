package com.engineeringwithspringboot.digitalwallet.funding.topup;

import com.engineeringwithspringboot.digitalwallet.funding.web.ApiException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** {@code POST /top-ups}: 202, the top-up as it stands (the money arrives with the network's confirmation). */
@RestController
class TopUpsController {

    record View(UUID id, String accountId, long amount, String status, String chargeId) {
        static View of(TopUp t) {
            return new View(t.id(), t.accountId(), t.amount(), t.status(), t.chargeId());
        }
    }

    private final TopUps topUps;

    TopUpsController(TopUps topUps) {
        this.topUps = topUps;
    }

    @PostMapping("/top-ups")
    ResponseEntity<View> start(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                               @RequestBody TopUps.Request body) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(View.of(topUps.start(key, body)));
    }

    @GetMapping("/top-ups/{id}")
    View get(@PathVariable UUID id) {
        return View.of(topUps.find(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "no top-up " + id)));
    }
}
