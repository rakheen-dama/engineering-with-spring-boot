package com.engineeringwithspringboot.paymentsystem.payments.web;

import com.engineeringwithspringboot.paymentsystem.payments.charge.Charges;
import com.engineeringwithspringboot.paymentsystem.payments.charge.Outcome;
import com.engineeringwithspringboot.paymentsystem.payments.intent.Payments;
import com.engineeringwithspringboot.paymentsystem.payments.notify.Notifier;
import com.engineeringwithspringboot.paymentsystem.payments.web.Views.TransactionView;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal only: reconciliation-service settles transactions whose outcome we couldn't record (an inquiry answered,
 * or the settlement file listed them). Idempotent: settling a transaction again the same way changes nothing; a
 * different verdict on a settled transaction is a 409, which reconciliation records as a discrepancy.
 */
@RestController
@RequestMapping("/internal/transactions")
class InternalController {

    private final Charges charges;
    private final Payments payments;
    private final Notifier notifier;
    private final TransactionTemplate transactions;

    InternalController(Charges charges, Payments payments, Notifier notifier, TransactionTemplate transactions) {
        this.charges = charges;
        this.payments = payments;
        this.notifier = notifier;
        this.transactions = transactions;
    }

    @GetMapping("/{id}")
    TransactionView get(@PathVariable String id) {
        return TransactionView.of(payments.transaction(id).orElseThrow(() -> ApiException.notFound("transaction " + id)));
    }

    /** {@code status}: succeeded | failed. {@code resolvedBy}: inquiry | settlement. */
    record Resolution(String status, String authCode, String declineCode, String resolvedBy) {
    }

    @PostMapping("/{id}/resolve")
    TransactionView resolve(@PathVariable String id, @RequestBody Resolution resolution) {
        Outcome outcome = switch (resolution.status()) {
            case "succeeded" -> new Outcome.Approved(null, null, resolution.authCode());
            case "failed" -> new Outcome.Failed(null, null, resolution.declineCode(), resolution.resolvedBy());
            default -> throw ApiException.invalid("status must be succeeded or failed");
        };
        var tx = transactions.execute(s -> charges.resolve(id, outcome, resolution.resolvedBy()));
        payments.intent(tx.paymentIntentId()).ifPresent(notifier::changed);
        return TransactionView.of(tx);
    }
}
