package com.engineeringwithspringboot.temporal.payments;

import static com.engineeringwithspringboot.temporal.web.Strategies.pick;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
class PaymentController {

    private final Map<String, ChargeStrategy> strategies;

    PaymentController(Map<String, ChargeStrategy> strategies) {
        this.strategies = strategies;
    }

    @PostMapping("/payments/{orderId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, String> pay(@PathVariable String orderId, @RequestParam long amountCents, @RequestParam String strategy) {
        return Map.of("workflowId", pick(strategies, strategy).pay(orderId, amountCents));
    }
}
