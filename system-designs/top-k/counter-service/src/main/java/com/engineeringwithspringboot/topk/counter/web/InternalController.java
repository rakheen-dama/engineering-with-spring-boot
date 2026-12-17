package com.engineeringwithspringboot.topk.counter.web;

import com.engineeringwithspringboot.topk.counter.CounterProperties;
import com.engineeringwithspringboot.topk.counter.Stats;
import com.engineeringwithspringboot.topk.counter.store.Counts;
import com.engineeringwithspringboot.topk.counter.window.Window;
import java.time.InstantSource;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal only (the gateway routes nothing here). {@code /internal/top-k} is what topk-service calls in episodes 1-2
 * when it reads on demand or on a cache miss: one computation, against every shard, per call.
 */
@RestController
class InternalController {

    private final Counts counts;
    private final Stats stats;
    private final InstantSource clock;
    private final CounterProperties properties;

    InternalController(Counts counts, Stats stats, InstantSource clock, CounterProperties properties) {
        this.counts = counts;
        this.stats = stats;
        this.clock = clock;
        this.properties = properties;
    }

    @GetMapping("/internal/top-k")
    Map<String, Object> topK(@RequestParam String window, @RequestParam(defaultValue = "1000") int k) {
        var w = Window.of(window);
        checkK(k);
        if (!counts.windows().contains(w)) {
            throw new IllegalArgumentException(w.key() + " is not kept in this mode");
        }
        var now = clock.instant();
        var bounds = w.bounds(now);
        counts.prepare(now);
        var top = counts.top(w, now, k);
        stats.computed(true);
        return Map.of("window", w.key(), "start", bounds.start(), "end", bounds.end(), "asOf", now, "videos", top);
    }

    /** What one top K reads (episodes 8 and 9): every query of it on every shard, under EXPLAIN ANALYZE. */
    @GetMapping("/internal/explain")
    Map<String, Object> explain(@RequestParam String window, @RequestParam(defaultValue = "10") int k) {
        checkK(k);
        var explained = counts.explain(Window.of(window), clock.instant(), k);
        return Map.of("rowsRead", explained.stream().mapToLong(Counts.Explained::rowsRead).sum(),
                "queries", explained);
    }

    private void checkK(int k) {
        if (k < 1 || k > properties.keep()) {
            throw new IllegalArgumentException("k must be 1-" + properties.keep());
        }
    }

    @GetMapping("/internal/stats")
    Map<String, Object> stats() {
        return stats.report();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    /** The rolling hour moved on under this read (another instance slid it further): read again. */
    @ExceptionHandler(IllegalStateException.class)
    ProblemDetail tryAgain(IllegalStateException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }
}
