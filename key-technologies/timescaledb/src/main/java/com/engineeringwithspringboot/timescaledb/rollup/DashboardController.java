package com.engineeringwithspringboot.timescaledb.rollup;

import static com.engineeringwithspringboot.timescaledb.web.Strategies.pick;

import com.engineeringwithspringboot.timescaledb.db.Explain;
import com.engineeringwithspringboot.timescaledb.db.Plan;
import com.engineeringwithspringboot.timescaledb.db.Rollups;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/dashboard")
class DashboardController {

    private final Map<String, Dashboard> strategies;
    private final Fleet fleet;
    private final Rollups rollups;
    private final Explain explain;

    DashboardController(Map<String, Dashboard> strategies, Fleet fleet, Rollups rollups, Explain explain) {
        this.strategies = strategies;
        this.fleet = fleet;
        this.rollups = rollups;
        this.explain = explain;
    }

    /** {@code curl -XPUT localhost:8080/dashboard/reset}: three days of 8 backing-off hosts, every rollup refreshed. */
    @PutMapping("/reset")
    void reset() {
        fleet.load("cpu_dash", Fleet.START, Fleet.START.plusDays(3), Duration.ofSeconds(10), 8, Fleet.Agent.SHEDDING);
        // The hourly rollups read the minutes, so the minutes go first.
        for (var aggregate : List.of("cpu_dash_1m", "cpu_dash_1h_avg", "cpu_dash_1h")) {
            rollups.refresh(aggregate, null, null);
        }
    }

    /** {@code curl 'localhost:8080/dashboard/hourly?strategy=rollup&from=2026-01-08T00:00Z&to=2026-01-11T00:00Z'} */
    @GetMapping("/hourly")
    List<Point> hourly(@RequestParam String strategy,
                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        return explain.statement(pick(strategies, strategy).hourly(from, to)).query(Point.class).list();
    }

    @GetMapping("/hourly/plan")
    Plan plan(@RequestParam String strategy,
              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        return explain.plan(pick(strategies, strategy).hourly(from, to));
    }
}
