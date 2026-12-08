package com.engineeringwithspringboot.redis.counter;

import static com.engineeringwithspringboot.redis.web.Strategies.pick;

import io.lettuce.core.api.sync.RedisCommands;
import java.math.BigDecimal;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/products")
class ProductController {

    record ProductView(Product product, long views) {
    }

    private final ProductCatalog catalog;
    private final Map<String, ViewCounter> counters;
    private final RedisCommands<String, String> redis;

    ProductController(ProductCatalog catalog, Map<String, ViewCounter> counters, RedisCommands<String, String> redis) {
        this.catalog = catalog;
        this.counters = counters;
        this.redis = redis;
    }

    @PutMapping("/{id}")
    void save(@PathVariable String id, @RequestParam String name, @RequestParam BigDecimal price) {
        catalog.save(new Product(id, name, price));
    }

    @GetMapping("/{id}")
    ResponseEntity<ProductView> find(@PathVariable String id) {
        var views = redis.get(ViewCounter.key(id));
        return ResponseEntity.of(catalog.find(id).map(p -> new ProductView(p, views == null ? 0 : Long.parseLong(views))));
    }

    @PostMapping("/{id}/views")
    void view(@PathVariable String id, @RequestParam String strategy) {
        pick(counters, strategy).view(id);
    }
}
