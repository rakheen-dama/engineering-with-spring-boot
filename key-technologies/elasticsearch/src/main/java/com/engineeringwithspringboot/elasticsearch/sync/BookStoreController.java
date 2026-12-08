package com.engineeringwithspringboot.elasticsearch.sync;

import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.Map;

import static com.engineeringwithspringboot.elasticsearch.web.Strategies.pick;

@RestController
@RequestMapping("/synced-books")
class BookStoreController {

    private final Map<String, BookStore> strategies;

    BookStoreController(Map<String, BookStore> strategies) {
        this.strategies = strategies;
    }

    @PostMapping("/index")
    void createIndex(@RequestParam String strategy) throws IOException {
        pick(strategies, strategy).createIndex();
    }

    @PostMapping
    Map<String, Long> create(@RequestParam String strategy, @RequestParam String title, @RequestParam BigDecimal price)
            throws IOException {
        return Map.of("id", pick(strategies, strategy).create(title, price));
    }

    @PutMapping("/{id}/price")
    void reprice(@PathVariable long id, @RequestParam String strategy, @RequestParam BigDecimal price) throws IOException {
        pick(strategies, strategy).reprice(id, price);
    }
}
