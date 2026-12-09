package com.engineeringwithspringboot.temporal.address;

import static com.engineeringwithspringboot.temporal.web.Strategies.pick;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/shipments/{orderId}")
class ShipmentController {

    private final Map<String, ShipmentStrategy> strategies;

    ShipmentController(Map<String, ShipmentStrategy> strategies) {
        this.strategies = strategies;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, String> ship(@PathVariable String orderId, @RequestParam String address, @RequestParam String strategy) {
        return Map.of("workflowId", pick(strategies, strategy).ship(orderId, address));
    }

    /** 200 with the new address, or 409 with the workflow's reason. */
    @PutMapping("/address")
    ResponseEntity<AddressChange> changeAddress(@PathVariable String orderId, @RequestParam String address, @RequestParam String strategy) {
        var change = pick(strategies, strategy).changeAddress(orderId, address);
        return ResponseEntity.status(change instanceof AddressChange.Accepted ? HttpStatus.OK : HttpStatus.CONFLICT).body(change);
    }

    @PostMapping("/dispatched")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void dispatched(@PathVariable String orderId, @RequestParam String strategy) {
        pick(strategies, strategy).dispatched(orderId);
    }

    @PostMapping("/delivered")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void delivered(@PathVariable String orderId, @RequestParam String strategy) {
        pick(strategies, strategy).delivered(orderId);
    }
}
