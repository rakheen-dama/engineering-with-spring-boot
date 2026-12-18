package com.engineeringwithspringboot.showcase.paymentsystem.payments.web;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.intents.PaymentIntents;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.intents.Payments;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.merchants.Merchants;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.stream.ChangeStreamState;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Ids;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.NotFound;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.web.Views.CardView;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.web.Views.PaymentIntentView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What the dashboard's merchant screens read ({@code /api/...} at the gateway, which checked the session). */
@RestController
@RequestMapping("/dashboard")
class DashboardController {

    record PaymentRow(String id, long amount, String currency, String description, String status, String lastError,
                      CardView card, int attempts, Instant createdAt, Instant updatedAt) {

        static PaymentRow of(PaymentIntents.Listed p) {
            return new PaymentRow(p.id(), p.amount(), p.currency(), p.description(), p.status(), p.lastError(),
                    CardView.of(p.cardBrand(), p.cardLast4()), p.attempts(), p.createdAt(), p.updatedAt());
        }
    }

    record PaymentPage(List<PaymentRow> items, String nextCursor) {
    }

    record Developers(String merchantId, String name, String publishableKey) {
    }

    private final PaymentIntents intents;
    private final Payments payments;
    private final PaymentViews views;
    private final Merchants merchants;
    private final ChangeStreamState stream;

    DashboardController(PaymentIntents intents, Payments payments, PaymentViews views, Merchants merchants,
                        ChangeStreamState stream) {
        this.intents = intents;
        this.payments = payments;
        this.views = views;
        this.merchants = merchants;
        this.stream = stream;
    }

    @Operation(summary = "The merchant's payments, newest first")
    @GetMapping("/payments")
    PaymentPage payments(@Parameter(hidden = true) @RequestHeader("X-Merchant-Id") String merchantId,
                         @RequestParam(required = false)
                         @Pattern(regexp = "requires_payment_method|processing|succeeded|canceled",
                                 message = "must be requires_payment_method, processing, succeeded or canceled") String status,
                         @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
                         @RequestParam(required = false) String cursor) {
        var page = intents.page(merchantId, status, cursor, limit);
        return new PaymentPage(page.items().stream().map(PaymentRow::of).toList(), page.nextCursor());
    }

    @Operation(summary = "A payment and its attempts, oldest first")
    @GetMapping("/payments/{id}")
    PaymentIntentView payment(@Parameter(hidden = true) @RequestHeader("X-Merchant-Id") String merchantId,
                              @PathVariable String id) {
        return views.of(payments.get(merchantId, Ids.intent(id)));
    }

    @Operation(summary = "Cancel a payment that awaits a card")
    @PostMapping("/payments/{id}/cancel")
    PaymentIntentView cancel(@Parameter(hidden = true) @RequestHeader("X-Merchant-Id") String merchantId,
                             @PathVariable String id) {
        return views.of(payments.cancel(merchantId, Ids.intent(id)));
    }

    @Operation(summary = "The merchant's publishable key; the secret one is shown at onboarding only")
    @GetMapping("/developers")
    Developers developers(@Parameter(hidden = true) @RequestHeader("X-Merchant-Id") String merchantId) {
        return merchants.find(merchantId).map(m -> new Developers(m.id(), m.name(), m.publishableKey()))
                .orElseThrow(() -> new NotFound("no such merchant"));
    }

    @Operation(summary = "How the change stream is doing")
    @GetMapping("/change-stream")
    ChangeStreamState.View changeStream() {
        return stream.now();
    }
}
