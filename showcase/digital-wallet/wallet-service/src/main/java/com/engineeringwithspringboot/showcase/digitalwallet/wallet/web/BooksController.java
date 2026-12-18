package com.engineeringwithspringboot.showcase.digitalwallet.wallet.web;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.books.LedgerCheck;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.books.LedgerChecks;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The operator's question to the ledger: does it add up? */
@RestController
@RequestMapping("/api/books/ledger")
class BooksController {

    record Last(LedgerCheck check) {
    }

    private final Callers callers;
    private final LedgerChecks checks;

    BooksController(Callers callers, LedgerChecks checks) {
        this.callers = callers;
        this.checks = checks;
    }

    @Operation(summary = "What the last check of the ledger found; null before the first")
    @GetMapping
    Last last(@Parameter(hidden = true) @RequestHeader(Callers.USER) String userId) {
        callers.operator(userId);
        return new Last(checks.last().orElse(null));
    }

    @Operation(summary = "Check the ledger now", description = "Reads every entry in one snapshot, for at most 20 s (then "
            + "503 busy). 409 check-running while another one runs, here or on its schedule.")
    @PostMapping
    LedgerCheck check(@Parameter(hidden = true) @RequestHeader(Callers.USER) String userId) {
        callers.operator(userId);
        return checks.run();
    }
}
