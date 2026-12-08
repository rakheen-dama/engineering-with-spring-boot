package com.engineeringwithspringboot.elasticsearch.pagination;

import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.Map;

import static com.engineeringwithspringboot.elasticsearch.web.Strategies.pick;

@RestController
@RequestMapping("/catalog")
class PagerController {

    private final Map<String, Pager> strategies;
    private final Catalog catalog;

    PagerController(Map<String, Pager> strategies, Catalog catalog) {
        this.strategies = strategies;
        this.catalog = catalog;
    }

    @PostMapping("/seed")
    void seed(@RequestParam int books) throws IOException {
        catalog.createIndex();
        catalog.seed(0, books);
    }

    /** Walks the whole catalogue and reports how many books it saw. */
    @GetMapping("/walk")
    Map<String, Integer> walk(@RequestParam String strategy, @RequestParam(defaultValue = "500") int pageSize)
            throws IOException {
        var ids = pick(strategies, strategy).walk(pageSize, page -> { });
        return Map.of("books", ids.size(), "distinct", (int) ids.stream().distinct().count());
    }
}
