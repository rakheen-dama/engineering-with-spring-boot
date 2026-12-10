package com.engineeringwithspringboot.datamodeling.snapshots;

import com.engineeringwithspringboot.datamodeling.web.Params;
import com.engineeringwithspringboot.datamodeling.web.Strategies;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Episode 4b's endpoints, under {@code /snapshots}. */
@RestController
class OrdersController {

    private final Map<String, Orders> options;

    OrdersController(Map<String, Orders> options) {
        this.options = options;
    }

    @PostMapping("/snapshots/products")
    Map<String, Long> product(@RequestParam String strategy, @RequestParam String name, @RequestParam int priceCents) {
        return Map.of("id", Strategies.pick(options, strategy).createProduct(name, priceCents));
    }

    @PutMapping("/snapshots/products/{id}/price")
    void price(@RequestParam String strategy, @PathVariable long id, @RequestParam int priceCents) {
        Strategies.pick(options, strategy).changePrice(id, priceCents);
    }

    @PostMapping("/snapshots/orders")
    Map<String, Long> order(@RequestParam String strategy, @RequestParam long productId, @RequestParam int quantity) {
        return Map.of("id", Strategies.pick(options, strategy).placeOrder(productId, Params.positive("quantity", quantity)));
    }

    @GetMapping("/snapshots/orders/{id}")
    Map<String, Long> total(@RequestParam String strategy, @PathVariable long id) {
        return Map.of("totalCents", Strategies.pick(options, strategy).totalCents(id));
    }
}
