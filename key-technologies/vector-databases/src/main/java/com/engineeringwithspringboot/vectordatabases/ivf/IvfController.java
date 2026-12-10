package com.engineeringwithspringboot.vectordatabases.ivf;

import static com.engineeringwithspringboot.vectordatabases.web.Strategies.pick;

import com.engineeringwithspringboot.vectordatabases.db.Explain;
import com.engineeringwithspringboot.vectordatabases.points.Points;
import com.engineeringwithspringboot.vectordatabases.points.Recall;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** Episode 4: {@code curl -XPUT 'localhost:8080/points/ivf?strategy=ivf-early'}, then {@code GET .../recall}. */
@RestController
@RequestMapping("/points/ivf")
class IvfController {

    record Index(String index, long bytes) {
    }

    private final Map<String, IvfBuild> strategies;
    private final Points points;
    private final Recall recall;
    private final Explain explain;

    IvfController(Map<String, IvfBuild> strategies, Points points, Recall recall, Explain explain) {
        this.strategies = strategies;
        this.points = points;
        this.recall = recall;
        this.explain = explain;
    }

    @PutMapping
    Index build(@RequestParam String strategy) {
        var build = pick(strategies, strategy);
        build.build();
        return new Index(build.index(), points.bytes(build.index()));
    }

    @GetMapping("/nearest")
    List<Long> nearest(@RequestParam String strategy, @RequestParam int qid, @RequestParam(defaultValue = "10") int k) {
        return explain.ids(pick(strategies, strategy).nearest(points.query(qid).vector(), k));
    }

    /** {@code probes} sets {@code ivfflat.probes} (default sqrt(lists)). */
    @GetMapping("/recall")
    Recall.Result recall(@RequestParam String strategy, @RequestParam(defaultValue = "10") int k,
                         @RequestParam(required = false) Integer probes) {
        var build = pick(strategies, strategy);
        return recall.of(points.queries(), k, q -> {
            var query = build.nearest(q.vector(), k);
            return probes == null ? query : query.with("ivfflat.probes", probes.toString());
        });
    }
}
