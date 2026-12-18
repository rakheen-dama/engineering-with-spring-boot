package com.engineeringwithspringboot.showcase.digitalwallet.outside.network;

import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.InvalidInput;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The payment network as funding-service sees it (contracts/openapi/network-api.yaml). */
@RestController
@RequestMapping("/v1")
class NetworkController {

    /** Beyond this a number isn't exact everywhere JSON is read. */
    private static final long MOST = 9_007_199_254_740_991L;

    record Token(@NotNull String token) {
    }

    record Linked(String id, String kind, String brand, String last4) {
    }

    record NewPayment(@NotNull @Min(1) @Max(MOST) Long amount, @NotNull @Size(max = 64) String paymentMethod,
                      @NotNull @Size(min = 1, max = 64) String reference) {
    }

    private final Payments payments;

    NetworkController(Payments payments) {
        this.payments = payments;
    }

    @Operation(summary = "Turn a one-time token into a card or bank that can be charged or paid")
    @PostMapping("/payment-methods")
    @ResponseStatus(HttpStatus.CREATED)
    Linked link(@Valid @RequestBody Token token) {
        var method = PaymentMethod.ofToken(token.token())
                .orElseThrow(() -> new InvalidInput("token", "is not one of the test tokens"));
        return new Linked(method.id(), method.card() ? "card" : "bank", method.brand(), method.last4());
    }

    @Operation(summary = "Charge a card")
    @PostMapping("/charges")
    ResponseEntity<Payment> charge(@RequestHeader(name = "Idempotency-Key", required = false) String key,
                                   @Valid @RequestBody NewPayment charge) {
        return create(Kind.CHARGE, key, charge);
    }

    @Operation(summary = "Pay money to a bank account")
    @PostMapping("/payouts")
    ResponseEntity<Payment> payout(@RequestHeader(name = "Idempotency-Key", required = false) String key,
                                   @Valid @RequestBody NewPayment payout) {
        return create(Kind.PAYOUT, key, payout);
    }

    @Operation(summary = "The charge for a reference, or all charges, oldest first")
    @GetMapping("/charges")
    Payments.Page charges(@RequestParam(required = false) @Size(max = 64) String reference,
                          @RequestParam(required = false) @Pattern(regexp = "[0-9]{1,18}", message = AFTER) String after,
                          @RequestParam(defaultValue = "100") @Min(1) @Max(500) int limit) {
        return page(Kind.CHARGE, reference, after, limit);
    }

    @Operation(summary = "The payout for a reference, or all payouts, oldest first")
    @GetMapping("/payouts")
    Payments.Page payouts(@RequestParam(required = false) @Size(max = 64) String reference,
                          @RequestParam(required = false) @Pattern(regexp = "[0-9]{1,18}", message = AFTER) String after,
                          @RequestParam(defaultValue = "100") @Min(1) @Max(500) int limit) {
        return page(Kind.PAYOUT, reference, after, limit);
    }

    private static final String AFTER = "is not one this API gave out";

    private ResponseEntity<Payment> create(Kind kind, String key, NewPayment payment) {
        if (key == null || key.isEmpty() || key.length() > 255) {
            throw new InvalidInput("Idempotency-Key", "must be 1 to 255 characters");
        }
        var created = payments.create(kind, key, payment.amount(), payment.paymentMethod(), payment.reference());
        return ResponseEntity.status(created.first() ? HttpStatus.CREATED : HttpStatus.OK).body(created.payment());
    }

    private Payments.Page page(Kind kind, String reference, String after, int limit) {
        if (reference != null && reference.indexOf('\0') >= 0) {
            throw new InvalidInput("reference", "must not contain a NUL character");
        }
        return payments.page(kind, reference, after == null ? 0 : Long.parseLong(after), limit);
    }
}
