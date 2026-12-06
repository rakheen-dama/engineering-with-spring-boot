package com.engineeringwithspringboot.contention.web;

import com.engineeringwithspringboot.contention.UnknownStrategyException;
import com.engineeringwithspringboot.contention.inventory.InventoryItems;
import com.engineeringwithspringboot.contention.inventory.InventoryStrategy;
import com.engineeringwithspringboot.contention.inventory.ReserveResult;
import com.engineeringwithspringboot.contention.web.BookingController.BookingRequest;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Episode 9: interchangeable inventory. */
@RestController
public class InventoryController {

    public record CreateItemRequest(String name, int onHand) {
    }

    private final Map<String, InventoryStrategy> strategies;
    private final InventoryItems items;

    public InventoryController(Map<String, InventoryStrategy> strategies, InventoryItems items) {
        this.strategies = Map.copyOf(strategies);
        this.items = items;
    }

    @PostMapping("/api/items")
    @ResponseStatus(HttpStatus.CREATED)
    public InventoryItems.Stats create(@RequestBody CreateItemRequest request) {
        return items.stats(items.create(request.name(), request.onHand()));
    }

    @GetMapping("/api/items/{itemId}/stats")
    public InventoryItems.Stats stats(@PathVariable long itemId) {
        return items.stats(itemId);
    }

    @PostMapping("/api/items/{itemId}/reservations")
    public ResponseEntity<Map<String, Object>> reserve(@PathVariable long itemId,
                                                       @RequestParam(defaultValue = "unit-pool") String strategy,
                                                       @RequestParam(defaultValue = "1") int quantity,
                                                       @RequestParam(defaultValue = "600") long ttlSeconds,
                                                       @RequestBody BookingRequest request) {
        var result = UnknownStrategyException.lookup(strategies, strategy)
                .reserve(itemId, request.userId(), quantity, Duration.ofSeconds(ttlSeconds));
        return switch (result) {
            case ReserveResult.Reserved(long holdId) ->
                    ResponseEntity.status(HttpStatus.CREATED).body(Map.of("holdId", holdId));
            case ReserveResult.OutOfStock() ->
                    ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "out of stock"));
        };
    }

    @PostMapping("/api/holds/{holdId}/claim")
    public ResponseEntity<Map<String, Object>> claim(@PathVariable long holdId,
                                                     @RequestParam(defaultValue = "unit-pool") String strategy) {
        return UnknownStrategyException.lookup(strategies, strategy).claim(holdId)
                ? ResponseEntity.ok(Map.of("claimed", true))
                : ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "hold expired or already used"));
    }

    @PostMapping("/api/holds/{holdId}/release")
    public ResponseEntity<Map<String, Object>> release(@PathVariable long holdId,
                                                       @RequestParam(defaultValue = "unit-pool") String strategy) {
        return UnknownStrategyException.lookup(strategies, strategy).release(holdId)
                ? ResponseEntity.ok(Map.of("released", true))
                : ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "hold not active"));
    }
}
