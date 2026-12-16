package com.engineeringwithspringboot.digitalwallet.wallet.ledger;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Internal (not routed by the gateway): the reconciliation report. */
@RestController
class LedgerController {

    private final LedgerCheck check;

    LedgerController(LedgerCheck check) {
        this.check = check;
    }

    @GetMapping("/internal/ledger/check")
    LedgerCheck.Report check() {
        return check.run();
    }
}
