package com.engineeringwithspringboot.showcase.digitalwallet.funding.books;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.web.Caller;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The operator's "Do we agree with the network?". Nothing here moves money. */
@RestController
@RequestMapping("/api/books/network")
class BooksController {

    record Books(NetworkCheck check, List<NetworkCheck.Difference> needsPerson) {
    }

    private final NetworkChecks checks;
    private final Comparison comparison;

    BooksController(NetworkChecks checks, Comparison comparison) {
        this.checks = checks;
        this.comparison = comparison;
    }

    @Operation(summary = "What the last comparison found (null before the first), and who waits for a person now")
    @GetMapping
    Books last(@Parameter(hidden = true) @RequestHeader(name = Caller.HEADER, required = false) String user) {
        Caller.operator(user);
        return new Books(checks.last().orElse(null), comparison.needsPerson());
    }

    @Operation(summary = "Compare with the network and the ledger now")
    @PostMapping
    NetworkCheck check(@Parameter(hidden = true) @RequestHeader(name = Caller.HEADER, required = false) String user) {
        Caller.operator(user);
        return checks.check();
    }
}
