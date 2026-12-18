package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.deliveries;

import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.deliveries.DeliveryLog.Delivery;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.support.NotFound;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/dashboard")
class DeliveriesController {

    record DeliveryList(List<Delivery> items) {
    }

    private final DeliveryLog log;

    DeliveriesController(DeliveryLog log) {
        this.log = log;
    }

    @Operation(summary = "The delivery log, newest first")
    @GetMapping("/webhook-deliveries")
    DeliveryLog.Page list(@Parameter(hidden = true) @RequestHeader("X-Merchant-Id") String merchantId,
                          @RequestParam(required = false)
                          @Pattern(regexp = "pending|delivered|failed", message = "must be pending, delivered or failed")
                          String status,
                          @RequestParam(required = false)
                          @Pattern(regexp = "we_[0-9a-f]{24}", message = "must be an endpoint's id") String endpointId,
                          @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
                          @RequestParam(required = false) String cursor) {
        return log.page(merchantId, status, endpointId, limit, cursor);
    }

    @Operation(summary = "One delivery, with what was sent and every attempt")
    @GetMapping("/webhook-deliveries/{id}")
    DeliveryLog.Detail one(@Parameter(hidden = true) @RequestHeader("X-Merchant-Id") String merchantId,
                           @PathVariable String id) {
        if (!id.matches("[0-9]{1,18}")) {
            throw new NotFound("no such webhook delivery");
        }
        return log.detail(merchantId, Long.parseLong(id));
    }

    @Operation(summary = "The deliveries about a payment, oldest first; empty for a payment it knows nothing of")
    @GetMapping("/payments/{id}/webhooks")
    DeliveryList about(@Parameter(hidden = true) @RequestHeader("X-Merchant-Id") String merchantId,
                       @PathVariable String id) {
        return new DeliveryList(id.matches("pi_[0-9A-Za-z]{24}") ? log.about(merchantId, id) : List.of());
    }
}
