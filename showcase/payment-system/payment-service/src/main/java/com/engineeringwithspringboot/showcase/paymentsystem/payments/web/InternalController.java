package com.engineeringwithspringboot.showcase.paymentsystem.payments.web;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.charges.Charges;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.charges.Transactions;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.charges.Verdict;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.merchants.Merchants;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Ids;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.InvalidInput;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.NotFound;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.web.Views.TransactionState;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Asked by other services, never routed: the gateway's key lookup, and reconciliation's questions and verdicts. */
@RestController
@RequestMapping("/internal")
class InternalController {

    record Resolution(
            @NotNull @Pattern(regexp = "succeeded|failed", message = "must be succeeded or failed") String status,
            @NotNull @Pattern(regexp = "inquiry|settlement", message = "must be inquiry or settlement") String resolvedBy,
            @Size(max = 100) String authCode,
            @Size(max = 100) String declineCode,
            @Pattern(regexp = "[0-9]{4}", message = "must be four digits") String last4) {
    }

    private final Merchants merchants;
    private final Transactions transactions;
    private final Charges charges;

    InternalController(Merchants merchants, Transactions transactions, Charges charges) {
        this.merchants = merchants;
        this.transactions = transactions;
        this.charges = charges;
    }

    @Operation(summary = "The merchant behind a publishable key, and the key its requests are signed with")
    @GetMapping("/signing-keys/{publishableKey}")
    ResponseEntity<Merchants.SigningKey> signingKey(@PathVariable String publishableKey) {
        if (!publishableKey.matches("[0-9A-Za-z_-]{1,100}")) {
            throw new NotFound("no such key");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(merchants.signingKey(publishableKey).orElseThrow(() -> new NotFound("no such key")));
    }

    @Operation(summary = "A charge as it is now")
    @GetMapping("/transactions/{id}")
    TransactionState transaction(@PathVariable String id) {
        return TransactionState.of(transactions.find(Ids.transaction(id))
                .orElseThrow(() -> new NotFound("no such transaction")));
    }

    @Operation(summary = "Settle an open charge with the network's verdict; repeating it changes nothing")
    @PostMapping("/transactions/{id}/resolution")
    TransactionState resolve(@PathVariable String id, @Valid @RequestBody Resolution body) {
        if (body.status().equals("failed") && (body.declineCode() == null || body.declineCode().isBlank())) {
            throw new InvalidInput("declineCode", "is needed when the status is failed");   // the merchant is told why
        }
        return TransactionState.of(charges.resolve(Ids.transaction(id), Verdict.from(body.resolvedBy(), body.status(),
                body.last4(), body.authCode(), body.declineCode())));
    }
}
