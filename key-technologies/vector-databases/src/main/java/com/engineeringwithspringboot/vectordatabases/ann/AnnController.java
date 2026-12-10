package com.engineeringwithspringboot.vectordatabases.ann;

import static com.engineeringwithspringboot.vectordatabases.web.Strategies.pick;

import com.engineeringwithspringboot.vectordatabases.db.Explain;
import com.engineeringwithspringboot.vectordatabases.db.Plan;
import com.engineeringwithspringboot.vectordatabases.points.Points;
import com.engineeringwithspringboot.vectordatabases.points.Recall;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** Episode 2: {@code curl 'localhost:8080/points/nearest?strategy=hnsw&qid=7'} */
@RestController
@RequestMapping("/points")
class AnnController {

    private final Map<String, NearestPoints> strategies;
    private final Points points;
    private final Recall recall;
    private final Explain explain;

    AnnController(Map<String, NearestPoints> strategies, Points points, Recall recall, Explain explain) {
        this.strategies = strategies;
        this.points = points;
        this.recall = recall;
        this.explain = explain;
    }

    @GetMapping("/nearest")
    List<Long> nearest(@RequestParam String strategy, @RequestParam int qid, @RequestParam(defaultValue = "10") int k) {
        return explain.ids(pick(strategies, strategy).nearest(points.query(qid).vector(), k));
    }

    @GetMapping("/nearest/plan")
    Plan plan(@RequestParam String strategy, @RequestParam int qid, @RequestParam(defaultValue = "10") int k) {
        return explain.plan(pick(strategies, strategy).nearest(points.query(qid).vector(), k));
    }

    /** Recall@k over the 100 query vectors; {@code ef} sets {@code hnsw.ef_search} (40 by default). */
    @GetMapping("/nearest/recall")
    Recall.Result recall(@RequestParam String strategy, @RequestParam(defaultValue = "10") int k,
                         @RequestParam(required = false) Integer ef) {
        var search = pick(strategies, strategy);
        return recall.of(points.queries(), k, q -> {
            var query = search.nearest(q.vector(), k);
            return ef == null ? query : query.with("hnsw.ef_search", ef.toString());
        });
    }
}
