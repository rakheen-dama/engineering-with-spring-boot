package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.web;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.history.History;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.ledger.Books;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** What a merchant may see, on the signed API and on the dashboard: its own payments and balance only. */
@RestController
class MerchantController {

    private static final String PAYMENT_ID = "pi_[0-9A-Za-z]{24}";

    record Balance(String object, List<Books.Money> available) {
    }

    private final History history;
    private final Books books;

    MerchantController(History history, Books books) {
        this.history = history;
        this.books = books;
    }

    @Operation(summary = "Every committed change of the payment, from the write-ahead log",
            description = "Empty when nothing has arrived: the change stream is behind, or there is no such payment.")
    @GetMapping({"/v1/payment-intents/{id}/history", "/dashboard/payments/{id}/history"})
    History.View history(@RequestHeader("X-Merchant-Id") String merchantId,
                         @PathVariable @Pattern(regexp = PAYMENT_ID, message = "is not a payment's id") String id) {
        return history.of(merchantId, id);
    }

    @Operation(summary = "What Copperbell owes the merchant, from the ledger")
    @GetMapping({"/v1/balance", "/dashboard/balance"})
    Balance balance(@RequestHeader("X-Merchant-Id") String merchantId) {
        return new Balance("balance", books.balance(merchantId));
    }
}
