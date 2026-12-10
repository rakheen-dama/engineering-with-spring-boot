package com.engineeringwithspringboot.vectordatabases.shape;

import static com.engineeringwithspringboot.vectordatabases.web.Strategies.pick;

import com.engineeringwithspringboot.vectordatabases.db.Explain;
import com.engineeringwithspringboot.vectordatabases.db.Plan;
import com.engineeringwithspringboot.vectordatabases.points.Points;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** Episode 3: {@code curl 'localhost:8080/points/shape/plan?strategy=similarity-desc&qid=7'} */
@RestController
@RequestMapping("/points/shape")
class ShapeController {

    private final Map<String, QueryShape> strategies;
    private final Points points;
    private final Explain explain;

    ShapeController(Map<String, QueryShape> strategies, Points points, Explain explain) {
        this.strategies = strategies;
        this.points = points;
        this.explain = explain;
    }

    @GetMapping
    List<Long> nearest(@RequestParam String strategy, @RequestParam int qid, @RequestParam(defaultValue = "10") int k) {
        return explain.ids(pick(strategies, strategy).nearest(points.query(qid).vector(), k));
    }

    @GetMapping("/plan")
    Plan plan(@RequestParam String strategy, @RequestParam int qid, @RequestParam(defaultValue = "10") int k) {
        return explain.plan(pick(strategies, strategy).nearest(points.query(qid).vector(), k));
    }
}
