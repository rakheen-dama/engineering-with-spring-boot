package com.engineeringwithspringboot.vectordatabases.filter;

import static com.engineeringwithspringboot.vectordatabases.web.Strategies.pick;

import com.engineeringwithspringboot.vectordatabases.db.Explain;
import com.engineeringwithspringboot.vectordatabases.db.Plan;
import com.engineeringwithspringboot.vectordatabases.points.Points;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/**
 * Episode 5: {@code curl -XPUT 'localhost:8080/points/filtered?strategy=filter-index'} once, then
 * {@code curl 'localhost:8080/points/filtered/plan?strategy=hnsw-only&qid=1&seller=517'}.
 */
@RestController
@RequestMapping("/points/filtered")
class FilterController {

    private final Map<String, FilteredSearch> strategies;
    private final Points points;
    private final Explain explain;

    FilterController(Map<String, FilteredSearch> strategies, Points points, Explain explain) {
        this.strategies = strategies;
        this.points = points;
        this.explain = explain;
    }

    @PutMapping
    void build(@RequestParam String strategy) {
        pick(strategies, strategy).build();
    }

    @GetMapping
    List<Long> nearest(@RequestParam String strategy, @RequestParam int qid, @RequestParam int seller,
                       @RequestParam(defaultValue = "10") int k) {
        return explain.ids(pick(strategies, strategy).nearest(points.query(qid).vector(), seller, k));
    }

    @GetMapping("/plan")
    Plan plan(@RequestParam String strategy, @RequestParam int qid, @RequestParam int seller,
              @RequestParam(defaultValue = "10") int k) {
        return explain.plan(pick(strategies, strategy).nearest(points.query(qid).vector(), seller, k));
    }
}
