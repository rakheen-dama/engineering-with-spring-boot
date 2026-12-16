package com.engineeringwithspringboot.digitalwallet.funding.cashout;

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

/** 202 with the payout as it stands; 422 if the wallet hasn't got the money (REJECTED). */
@RestController
class CashOutsController {

    record View(UUID id, String accountId, long amount, String status, String networkPayoutId) {
        static View of(Payout p) {
            return new View(p.id(), p.accountId(), p.amount(), p.status(), p.networkPayoutId());
        }
    }

    private final CashOuts cashOuts;
    private final Payouts payouts;

    CashOutsController(CashOuts cashOuts, Payouts payouts) {
        this.cashOuts = cashOuts;
        this.payouts = payouts;
    }

    @PostMapping("/cash-outs")
    ResponseEntity<View> start(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                               @RequestBody CashOuts.Request body) {
        var payout = cashOuts.start(key, body);
        var status = payout.status().equals("REJECTED") ? HttpStatus.UNPROCESSABLE_CONTENT : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(View.of(payout));
    }

    @GetMapping("/cash-outs/{id}")
    View get(@PathVariable UUID id) {
        return View.of(payouts.find(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "no cash-out " + id)));
    }
}
