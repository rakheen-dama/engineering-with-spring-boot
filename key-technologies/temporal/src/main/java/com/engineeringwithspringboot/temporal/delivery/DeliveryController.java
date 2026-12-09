package com.engineeringwithspringboot.temporal.delivery;

import static com.engineeringwithspringboot.temporal.web.Strategies.pick;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
class DeliveryController {

    private final Map<String, DeliveryStrategy> strategies;

    DeliveryController(Map<String, DeliveryStrategy> strategies) {
        this.strategies = strategies;
    }

    @PostMapping("/deliveries/{orderId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, String> track(@PathVariable String orderId, @RequestParam String strategy) {
        return Map.of("workflowId", pick(strategies, strategy).track(orderId));
    }

    /** The carrier's webhook. */
    @PostMapping("/carrier-events/{orderId}/delivered")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void delivered(@PathVariable String orderId, @RequestParam String strategy) {
        pick(strategies, strategy).carrierDelivered(orderId);
    }

    @GetMapping("/deliveries/{orderId}")
    Map<String, String> status(@PathVariable String orderId, @RequestParam String strategy) {
        return Map.of("status", pick(strategies, strategy).status(orderId));
    }
}
