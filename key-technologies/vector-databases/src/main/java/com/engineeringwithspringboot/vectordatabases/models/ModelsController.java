package com.engineeringwithspringboot.vectordatabases.models;

import static com.engineeringwithspringboot.vectordatabases.web.Strategies.pick;

import com.engineeringwithspringboot.vectordatabases.catalog.Hit;
import com.engineeringwithspringboot.vectordatabases.db.Explain;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.DataClassRowMapper;
import org.springframework.web.bind.annotation.*;

/**
 * Episode 8: {@code PUT /catalog/models/reset?strategy=in-place}, {@code PUT .../backfill?strategy=in-place&fraction=0.5},
 * then {@code GET .../search?strategy=in-place&q=a+comfy+couch}; {@code PUT .../cut-over} at the end.
 */
@RestController
@RequestMapping("/catalog/models")
class ModelsController {

    private final Map<String, ModelMigration> strategies;
    private final Explain explain;

    ModelsController(Map<String, ModelMigration> strategies, Explain explain) {
        this.strategies = strategies;
        this.explain = explain;
    }

    @PutMapping("/reset")
    void reset(@RequestParam String strategy) {
        pick(strategies, strategy).reset();
    }

    @PutMapping("/backfill")
    void backfill(@RequestParam String strategy, @RequestParam double fraction) {
        if (!(fraction >= 0 && fraction <= 1)) throw new IllegalArgumentException("fraction must be between 0 and 1, not " + fraction);
        pick(strategies, strategy).backfill(fraction);
    }

    @PutMapping("/cut-over")
    void cutOver(@RequestParam String strategy) {
        pick(strategies, strategy).cutOver();
    }

    @GetMapping("/search")
    List<Hit> search(@RequestParam String strategy, @RequestParam String q, @RequestParam(defaultValue = "10") int k) {
        return explain.list(pick(strategies, strategy).search(q, k), new DataClassRowMapper<>(Hit.class));
    }
}
