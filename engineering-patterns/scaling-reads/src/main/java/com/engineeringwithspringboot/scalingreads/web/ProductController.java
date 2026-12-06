package com.engineeringwithspringboot.scalingreads.web;

import com.engineeringwithspringboot.scalingreads.ProductReadStrategy;
import com.engineeringwithspringboot.scalingreads.ProductView;
import com.engineeringwithspringboot.scalingreads.ProductWriter;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.Map;

@RestController
@RequestMapping("/products")
public class ProductController {

    private final Map<String, ProductReadStrategy> strategies;
    private final ProductWriter writer;

    ProductController(Map<String, ProductReadStrategy> strategies, ProductWriter writer) {
        this.strategies = strategies;
        this.writer = writer;
    }

    @GetMapping("/{id}")
    ProductView getProduct(@PathVariable long id, @RequestParam String strategy) {
        return resolve(strategy).getProduct(id);
    }

    @PutMapping("/{id}/price")
    void updatePrice(@PathVariable long id,
                     @RequestParam BigDecimal price,
                     @RequestParam String strategy) {
        writer.updatePrice(id, price);
        resolve(strategy).onProductUpdated(id);
    }

    private ProductReadStrategy resolve(String name) {
        var s = strategies.get(name);
        if (s == null) throw new UnknownStrategyException(name);
        return s;
    }
}
