package com.engineeringwithspringboot.showcase.paymentsystem.payments.web;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.charges.Charges;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.idempotency.IdempotencyKey;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.intents.Payments;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Ids;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.web.Views.PaymentIntentView;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.web.Views.TransactionView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The merchants' signed API. The gateway checked the signature and says whose it is in {@code X-Merchant-Id}. */
@RestController
@RequestMapping("/v1/payment-intents")
class PaymentIntentsController {

    record NewPaymentIntent(
            @NotNull @Min(1) @Max(99_999_999) Long amount,
            @NotNull @Pattern(regexp = "usd|eur|gbp", message = "must be usd, eur or gbp") String currency,
            @Size(max = 200) String description) {
    }

    record NewCharge(
            @NotNull @Pattern(regexp = "tok_[0-9A-Za-z]{24}", message = "must be a card token (tok_...)") String paymentMethod) {
    }

    private final Payments payments;
    private final Charges charges;
    private final PaymentViews views;

    PaymentIntentsController(Payments payments, Charges charges, PaymentViews views) {
        this.payments = payments;
        this.charges = charges;
        this.views = views;
    }

    @Operation(summary = "Ask to collect an amount",
            description = "With an Idempotency-Key used before for the same request: the intent it created, as it is now")
    @Parameter(name = IdempotencyKey.HEADER, in = ParameterIn.HEADER, schema = @Schema(type = "string", maxLength = 255))
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    PaymentIntentView create(@Parameter(hidden = true) @RequestHeader("X-Merchant-Id") String merchantId,
                             @Valid @RequestBody NewPaymentIntent body, HttpServletRequest request) {
        return views.of(payments.create(merchantId, body.amount(), body.currency(), body.description(),
                SentBody.key(request)));
    }

    @Operation(summary = "An intent and every attempt to charge it, oldest first")
    @GetMapping("/{id}")
    PaymentIntentView get(@Parameter(hidden = true) @RequestHeader("X-Merchant-Id") String merchantId,
                          @PathVariable String id) {
        return views.of(payments.get(merchantId, Ids.intent(id)));
    }

    @Operation(summary = "Charge the intent with a card token", description = """
            201 whatever the outcome; the attempt's status says it. unknown: the network's answer didn't come, don't
            charge again. A retry with the same Idempotency-Key and body gets the same attempt, as it is now.""")
    @Parameter(name = IdempotencyKey.HEADER, in = ParameterIn.HEADER, schema = @Schema(type = "string", maxLength = 255))
    @PostMapping("/{id}/transactions")
    @ResponseStatus(HttpStatus.CREATED)
    TransactionView charge(@Parameter(hidden = true) @RequestHeader("X-Merchant-Id") String merchantId,
                           @PathVariable String id, @Valid @RequestBody NewCharge body, HttpServletRequest request) {
        return views.of(charges.charge(merchantId, Ids.intent(id), body.paymentMethod(), SentBody.key(request)));
    }

    @Operation(summary = "Cancel an intent that awaits a card")
    @PostMapping("/{id}/cancel")
    PaymentIntentView cancel(@Parameter(hidden = true) @RequestHeader("X-Merchant-Id") String merchantId,
                             @PathVariable String id) {
        return views.of(payments.cancel(merchantId, Ids.intent(id)));
    }
}
