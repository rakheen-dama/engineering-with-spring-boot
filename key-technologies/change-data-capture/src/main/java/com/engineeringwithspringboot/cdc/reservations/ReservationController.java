package com.engineeringwithspringboot.cdc.reservations;

import com.engineeringwithspringboot.cdc.web.Strategies;
import java.time.Duration;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** Episode 8. {@code ?strategy=} is cdc-timer or durable-job. */
@RestController
class ReservationController {

    private final Inventory inventory;
    private final Map<String, ReservationExpiry> strategies;

    ReservationController(Inventory inventory, Map<String, ReservationExpiry> strategies) {
        this.inventory = inventory;
        this.strategies = strategies;
    }

    @PutMapping("/stock/{sku}")
    void restock(@PathVariable String sku, @RequestParam int available) {
        inventory.restock(sku, available);
    }

    @GetMapping("/stock/{sku}")
    Map<String, Integer> stock(@PathVariable String sku) {
        return Map.of("available", inventory.available(sku), "released", inventory.releases(sku));
    }

    @PostMapping("/reservations")
    Map<String, Long> reserve(@RequestParam String strategy, @RequestParam String sku, @RequestParam int qty,
                              @RequestParam(defaultValue = "PT30S") Duration hold) {
        return Map.of("id", Strategies.pick(strategies, strategy).reserve(sku, qty, hold));
    }

    /** Simulates a restart of the strategy's process (in-memory state is dropped). */
    @PostMapping("/reservations/restart")
    void restart(@RequestParam String strategy) {
        Strategies.pick(strategies, strategy).restart();
    }
}
