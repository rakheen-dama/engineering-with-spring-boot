package com.engineeringwithspringboot.elasticsearch.concurrency;

import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.Map;

import static com.engineeringwithspringboot.elasticsearch.web.Strategies.pick;

@RestController
@RequestMapping("/stock")
class StockController {

    private final Map<String, StockSeller> strategies;

    StockController(Map<String, StockSeller> strategies) {
        this.strategies = strategies;
    }

    @PostMapping("/index")
    void createIndex(@RequestParam String strategy) throws IOException {
        pick(strategies, strategy).createIndex();
    }

    @PutMapping("/{id}")
    void restock(@PathVariable String id, @RequestParam String strategy, @RequestParam int copies) throws IOException {
        pick(strategies, strategy).restock(new StockedBook(id, id, copies));
    }

    @PostMapping("/{id}/sell")
    void sellOne(@PathVariable String id, @RequestParam String strategy) throws IOException {
        pick(strategies, strategy).sellOne(id);
    }
}
