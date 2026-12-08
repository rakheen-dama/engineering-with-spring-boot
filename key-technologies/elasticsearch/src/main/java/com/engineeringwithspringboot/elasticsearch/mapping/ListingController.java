package com.engineeringwithspringboot.elasticsearch.mapping;

import com.engineeringwithspringboot.elasticsearch.EsStats;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static com.engineeringwithspringboot.elasticsearch.web.Strategies.pick;

@RestController
@RequestMapping("/listings")
class ListingController {

    private final Map<String, ListingIndex> strategies;
    private final EsStats stats;

    ListingController(Map<String, ListingIndex> strategies, EsStats stats) {
        this.strategies = strategies;
        this.stats = stats;
    }

    @PostMapping("/index")
    void createIndex(@RequestParam String strategy) throws IOException {
        pick(strategies, strategy).createIndex();
    }

    @PostMapping
    Map<String, Integer> addAll(@RequestParam String strategy, @RequestBody List<Listing> listings) throws IOException {
        pick(strategies, strategy).addAll(listings);
        return Map.of("mappedFields", stats.mappedFields(ListingIndex.INDEX));
    }

    @GetMapping
    List<String> byAuthor(@RequestParam String strategy, @RequestParam String author) throws IOException {
        return pick(strategies, strategy).byAuthor(author);
    }
}
