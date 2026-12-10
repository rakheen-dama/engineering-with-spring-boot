package com.engineeringwithspringboot.vectordatabases.search;

import static com.engineeringwithspringboot.vectordatabases.web.Strategies.pick;

import com.engineeringwithspringboot.vectordatabases.catalog.Hit;
import com.engineeringwithspringboot.vectordatabases.db.Explain;
import com.engineeringwithspringboot.vectordatabases.db.Plan;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.DataClassRowMapper;
import org.springframework.web.bind.annotation.*;

/** Episode 1: {@code curl 'localhost:8080/catalog/search?strategy=semantic&q=somewhere+cozy+for+my+kitten'} */
@RestController
@RequestMapping("/catalog")
class SearchController {

    private final Map<String, CatalogSearch> strategies;
    private final Explain explain;

    SearchController(Map<String, CatalogSearch> strategies, Explain explain) {
        this.strategies = strategies;
        this.explain = explain;
    }

    @GetMapping("/search")
    List<Hit> search(@RequestParam String strategy, @RequestParam String q, @RequestParam(defaultValue = "10") int k) {
        return explain.list(pick(strategies, strategy).search(q, k), new DataClassRowMapper<>(Hit.class));
    }

    @GetMapping("/search/plan")
    Plan plan(@RequestParam String strategy, @RequestParam String q, @RequestParam(defaultValue = "10") int k) {
        return explain.plan(pick(strategies, strategy).search(q, k));
    }
}
