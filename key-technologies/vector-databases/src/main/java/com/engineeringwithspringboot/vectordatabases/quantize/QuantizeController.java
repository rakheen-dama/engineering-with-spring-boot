package com.engineeringwithspringboot.vectordatabases.quantize;

import static com.engineeringwithspringboot.vectordatabases.web.Strategies.pick;

import com.engineeringwithspringboot.vectordatabases.db.Explain;
import com.engineeringwithspringboot.vectordatabases.db.Plan;
import com.engineeringwithspringboot.vectordatabases.db.Query;
import com.engineeringwithspringboot.vectordatabases.points.Points;
import com.engineeringwithspringboot.vectordatabases.points.Recall;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** Episode 9: {@code curl 'localhost:8080/points/compact/recall?strategy=binary-rerank'} */
@RestController
@RequestMapping("/points/compact")
class QuantizeController {

    record Sizes(long fullVectorIndexBytes, long bitIndexBytes) {
    }

    private final Map<String, CompactSearch> strategies;
    private final Points points;
    private final Recall recall;
    private final Explain explain;

    QuantizeController(Map<String, CompactSearch> strategies, Points points, Recall recall, Explain explain) {
        this.strategies = strategies;
        this.points = points;
        this.recall = recall;
        this.explain = explain;
    }

    @GetMapping("/sizes")
    Sizes sizes() {
        return new Sizes(points.bytes("points_embedding_hnsw"), points.bytes("points_embedding_bq"));
    }

    @GetMapping
    List<Long> nearest(@RequestParam String strategy, @RequestParam int qid, @RequestParam(defaultValue = "10") int k) {
        return explain.ids(pick(strategies, strategy).nearest(points.query(qid).vector(), k));
    }

    @GetMapping("/plan")
    Plan plan(@RequestParam String strategy, @RequestParam int qid, @RequestParam(defaultValue = "10") int k) {
        return explain.plan(pick(strategies, strategy).nearest(points.query(qid).vector(), k));
    }

    @GetMapping("/recall")
    Recall.Result recall(@RequestParam String strategy, @RequestParam(defaultValue = "10") int k) {
        var search = pick(strategies, strategy);
        return recall.of(points.queries(), k, q -> search.nearest(q.vector(), k),
                q -> Query.of(
                        "SELECT id FROM points_flat ORDER BY embedding <=> ?::vector LIMIT ?", q.vector(), k));
    }
}
