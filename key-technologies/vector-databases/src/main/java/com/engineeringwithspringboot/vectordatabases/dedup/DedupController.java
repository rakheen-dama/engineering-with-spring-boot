package com.engineeringwithspringboot.vectordatabases.dedup;

import static com.engineeringwithspringboot.vectordatabases.web.Strategies.pick;

import com.engineeringwithspringboot.vectordatabases.db.Explain;
import com.engineeringwithspringboot.vectordatabases.db.Plan;
import com.engineeringwithspringboot.vectordatabases.points.Points;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** Episode 9b: {@code curl 'localhost:8080/points/duplicates/plan?strategy=threshold-in-where&qid=1'} */
@RestController
@RequestMapping("/points/duplicates")
class DedupController {

    static final double MAX_DISTANCE = 0.05;

    private final Map<String, NearDuplicates> strategies;
    private final Points points;
    private final Explain explain;

    DedupController(Map<String, NearDuplicates> strategies, Points points, Explain explain) {
        this.strategies = strategies;
        this.points = points;
        this.explain = explain;
    }

    @GetMapping
    List<Long> within(@RequestParam String strategy, @RequestParam int qid, @RequestParam(defaultValue = "5") int k) {
        return explain.ids(pick(strategies, strategy).within(points.query(qid).vector(), MAX_DISTANCE, k));
    }

    @GetMapping("/plan")
    Plan plan(@RequestParam String strategy, @RequestParam int qid, @RequestParam(defaultValue = "5") int k) {
        return explain.plan(pick(strategies, strategy).within(points.query(qid).vector(), MAX_DISTANCE, k));
    }
}
