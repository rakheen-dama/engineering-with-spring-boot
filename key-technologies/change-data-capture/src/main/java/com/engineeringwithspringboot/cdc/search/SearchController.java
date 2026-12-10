package com.engineeringwithspringboot.cdc.search;

import com.engineeringwithspringboot.cdc.web.Strategies;
import java.math.BigDecimal;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Episodes 1-3. {@code ?strategy=} is dual-write, poll-updated-at or cdc. */
@RestController
@RequestMapping("/products")
class SearchController {

    private final Map<String, IndexSync> strategies;
    private final SearchIndex indices;
    private final CdcIndexer cdc;

    SearchController(Map<String, IndexSync> strategies, SearchIndex indices, CdcIndexer cdc) {
        this.strategies = strategies;
        this.indices = indices;
        this.cdc = cdc;
    }

    @PostMapping
    Map<String, Long> create(@RequestParam String strategy, @RequestParam String name, @RequestParam BigDecimal price) {
        return Map.of("id", Strategies.pick(strategies, strategy).create(name, price));
    }

    @PutMapping("/{id}/price")
    void reprice(@RequestParam String strategy, @PathVariable long id, @RequestParam BigDecimal price) {
        Strategies.pick(strategies, strategy).reprice(id, price);
    }

    @DeleteMapping("/{id}")
    void delete(@RequestParam String strategy, @PathVariable long id) {
        Strategies.pick(strategies, strategy).delete(id);
    }

    /** What the strategy's search copy says about one product (404 if it has no document). */
    @GetMapping("/{id}/search-copy")
    ResponseEntity<SearchIndex.Hit> searchCopy(@RequestParam String strategy, @PathVariable long id) {
        return ResponseEntity.of(indices.get(Strategies.pick(strategies, strategy).index(), id));
    }

    @PostMapping("/rebuild")
    void rebuild() {
        cdc.rebuild();
    }
}
