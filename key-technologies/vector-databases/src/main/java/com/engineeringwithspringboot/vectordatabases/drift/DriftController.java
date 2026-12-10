package com.engineeringwithspringboot.vectordatabases.drift;

import static com.engineeringwithspringboot.vectordatabases.web.Strategies.pick;

import java.util.Map;
import org.springframework.web.bind.annotation.*;

/**
 * Episode 7: {@code curl -XPUT 'localhost:8080/points/growing/reset?strategy=hot-cold'}, then
 * {@code .../new-arrivals} and {@code .../compact} (all PUT).
 */
@RestController
@RequestMapping("/points/growing")
class DriftController {

    private final Map<String, Ingest> strategies;

    DriftController(Map<String, Ingest> strategies) {
        this.strategies = strategies;
    }

    @PutMapping("/reset")
    void reset(@RequestParam String strategy) {
        pick(strategies, strategy).reset();
    }

    @PutMapping("/new-arrivals")
    void addNewArrivals(@RequestParam String strategy) {
        pick(strategies, strategy).addNewArrivals();
    }

    @PutMapping("/compact")
    void compact(@RequestParam String strategy) {
        pick(strategies, strategy).compact();
    }
}
