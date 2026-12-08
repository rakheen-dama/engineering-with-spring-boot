package com.engineeringwithspringboot.elasticsearch.geo;

import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static com.engineeringwithspringboot.elasticsearch.web.Strategies.pick;

@RestController
@RequestMapping("/restaurants")
class NearbyController {

    private final Map<String, NearbySearch> strategies;

    NearbyController(Map<String, NearbySearch> strategies) {
        this.strategies = strategies;
    }

    @PostMapping("/index")
    void createIndex(@RequestParam String strategy) throws IOException {
        pick(strategies, strategy).createIndex();
    }

    @PostMapping
    void addAll(@RequestParam String strategy, @RequestBody List<Restaurant> restaurants) throws IOException {
        pick(strategies, strategy).addAll(restaurants);
    }

    @GetMapping
    List<String> within(@RequestParam String strategy, @RequestParam double lat, @RequestParam double lon,
                        @RequestParam double km) throws IOException {
        return pick(strategies, strategy).within(lat, lon, km);
    }
}
