package com.engineeringwithspringboot.timescaledb.model;

import static com.engineeringwithspringboot.timescaledb.web.Strategies.pick;

import com.engineeringwithspringboot.timescaledb.db.Explain;
import com.engineeringwithspringboot.timescaledb.db.Plan;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import com.engineeringwithspringboot.timescaledb.fleet.Sample;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/cpu")
class ModelController {

    record HostAverage(String host, double usage) {
    }

    private final Map<String, Metrics> strategies;
    private final Fleet fleet;
    private final Explain explain;

    ModelController(Map<String, Metrics> strategies, Fleet fleet, Explain explain) {
        this.strategies = strategies;
        this.fleet = fleet;
        this.explain = explain;
    }

    /** {@code curl -XPUT localhost:8080/cpu/reset}: three days of 8 hosts every 10 s, into both tables. */
    @PutMapping("/reset")
    void reset() {
        for (var metrics : strategies.values()) {
            fleet.load(metrics.table(), Fleet.START, Fleet.START.plusDays(3), Duration.ofSeconds(10), 8, Fleet.Agent.STEADY);
        }
    }

    @PostMapping("/samples")
    int write(@RequestParam String strategy, @RequestBody List<Sample> samples) {
        return fleet.insert(pick(strategies, strategy).table(), samples);
    }

    /** {@code curl 'localhost:8080/cpu/averages?strategy=hypertable&from=2026-01-09T10:00Z&to=2026-01-09T11:00Z'} */
    @GetMapping("/averages")
    List<HostAverage> averages(@RequestParam String strategy, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
                               @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        return explain.statement(pick(strategies, strategy).hostAverages(from, to)).query(HostAverage.class).list();
    }

    /** The same query under EXPLAIN ANALYZE: which chunks it read. */
    @GetMapping("/averages/plan")
    Plan plan(@RequestParam String strategy, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        return explain.plan(pick(strategies, strategy).hostAverages(from, to));
    }
}
