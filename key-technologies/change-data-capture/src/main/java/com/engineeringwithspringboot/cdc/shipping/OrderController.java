package com.engineeringwithspringboot.cdc.shipping;

import com.engineeringwithspringboot.cdc.web.Strategies;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** Episode 6. Every strategy's consumer runs all the time; {@code ?strategy=} picks whose emails to count. */
@RestController
@RequestMapping("/orders")
class OrderController {

    private final Orders orders;
    private final EmailQueue emails;
    private final Map<String, ShipmentEmails> strategies;

    OrderController(Orders orders, EmailQueue emails, Map<String, ShipmentEmails> strategies) {
        this.orders = orders;
        this.emails = emails;
        this.strategies = strategies;
    }

    @PostMapping
    Map<String, Long> place(@RequestParam String email) {
        return Map.of("id", orders.place(email));
    }

    @PostMapping("/{id}/ship")
    void ship(@PathVariable long id) {
        orders.ship(id);
    }

    @PostMapping("/legacy")
    Map<String, Long> importLegacy(@RequestParam String email) {
        return Map.of("id", orders.importLegacyShipped(email));
    }

    @PostMapping("/repair")
    Map<String, Integer> repair() {
        return Map.of("normalised", orders.normaliseLegacyStatuses());
    }

    @GetMapping("/{id}/emails")
    Map<String, Integer> emails(@RequestParam String strategy, @PathVariable long id) {
        return Map.of("sent", emails.sent(Strategies.pick(strategies, strategy).name(), id));
    }
}
