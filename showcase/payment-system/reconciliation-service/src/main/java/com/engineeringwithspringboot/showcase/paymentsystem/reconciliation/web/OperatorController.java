package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.web;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.inquiry.Inquiries;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.ledger.Books;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.settlement.Discrepancies;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.settlement.Runs;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.settlement.SettlementRunner;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support.Page;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The finance operator's screens: inquiries, settlement runs, discrepancies and the ledger. Nothing here moves money. */
@RestController
@RequestMapping("/operator")
class OperatorController {

    record NewRun(LocalDate date) {
    }

    record NewReview(@NotBlank @Size(max = 500) String note) {
    }

    private final Inquiries inquiries;
    private final Runs runs;
    private final SettlementRunner settlement;
    private final Discrepancies discrepancies;
    private final Books books;

    OperatorController(Inquiries inquiries, Runs runs, SettlementRunner settlement, Discrepancies discrepancies,
                       Books books) {
        this.inquiries = inquiries;
        this.runs = runs;
        this.settlement = settlement;
        this.discrepancies = discrepancies;
        this.books = books;
    }

    @Operation(summary = "Charges the card network is being asked about")
    @GetMapping("/inquiries")
    Page<Inquiries.View> inquiries(
            @RequestParam(defaultValue = "open")
            @Pattern(regexp = "open|resolved|gave_up|all", message = "must be open, resolved, gave_up or all") String state,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) String cursor) {
        return inquiries.page(state.equals("all") ? null : state, cursor, limit);
    }

    @GetMapping("/settlement-runs")
    Page<Runs.Run> runs(@RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
                        @RequestParam(required = false) String cursor) {
        return runs.page(cursor, limit);
    }

    @Operation(summary = "Fetch and match a day's settlement file now",
            description = "The run goes on in the background: read the list until it is done or failed.")
    @PostMapping("/settlement-runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Runs.Run run(@RequestHeader("X-User") String user, @RequestBody NewRun request) {
        return settlement.start(request.date(), user);
    }

    @Operation(summary = "Where the network's records and ours disagree")
    @GetMapping("/discrepancies")
    Page<Discrepancies.View> discrepancies(
            @RequestParam(defaultValue = "open")
            @Pattern(regexp = "open|closed|all", message = "must be open, closed or all") String state,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) String cursor) {
        return discrepancies.page(state.equals("all") ? null : state.equals("open"), cursor, limit);
    }

    @Operation(summary = "Mark a discrepancy reviewed, with a note", description = "Moves no money and doesn't close it.")
    @PostMapping("/discrepancies/{id}/review")
    Discrepancies.View review(@RequestHeader("X-User") String user,
                              @PathVariable @Pattern(regexp = "[0-9]{1,18}", message = "is not a discrepancy's id") String id,
                              @Valid @RequestBody NewReview request) {
        return discrepancies.review(Long.parseLong(id), request.note(), user);
    }

    @Operation(summary = "Every account's balance, and the total per currency, which must be zero")
    @GetMapping("/ledger")
    Books.Overview ledger() {
        return books.overview();
    }

    @Operation(summary = "References whose entries in network_receivable don't net to zero, oldest first")
    @GetMapping("/ledger/open-items")
    Page<Books.OpenItem> openItems(@RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
                                   @RequestParam(required = false) String cursor) {
        return books.openItems(cursor, limit);
    }

    @Operation(summary = "The journals of one reference, or the newest")
    @GetMapping("/ledger/journals")
    Page<Books.Journal> journals(@RequestParam(required = false)
                                 @Pattern(regexp = "[ -~]{1,200}", message = "is not a reference") String reference,
                                 @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
                                 @RequestParam(required = false) String cursor) {
        return books.journals(reference, cursor, limit);
    }
}
