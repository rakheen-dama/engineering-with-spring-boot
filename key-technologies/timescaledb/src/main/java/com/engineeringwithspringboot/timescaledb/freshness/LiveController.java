package com.engineeringwithspringboot.timescaledb.freshness;

import static com.engineeringwithspringboot.timescaledb.web.Strategies.pick;

import com.engineeringwithspringboot.timescaledb.db.Explain;
import com.engineeringwithspringboot.timescaledb.db.Plan;
import com.engineeringwithspringboot.timescaledb.db.Rollups;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import com.engineeringwithspringboot.timescaledb.rollup.Point;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/live")
class LiveController {

    static final Duration EVERY = Duration.ofSeconds(10);
    static final int HOSTS = 8;

    private final Map<String, LiveDashboard> strategies;
    private final Fleet fleet;
    private final Rollups rollups;
    private final Explain explain;
    private final JdbcClient jdbc;

    LiveController(Map<String, LiveDashboard> strategies, Fleet fleet, Rollups rollups, Explain explain, JdbcClient jdbc) {
        this.strategies = strategies;
        this.fleet = fleet;
        this.rollups = rollups;
        this.explain = explain;
        this.jdbc = jdbc;
    }

    /** {@code curl -XPUT localhost:8080/live/reset}: two hours, both rollups refreshed to the end of them. */
    @PutMapping("/reset")
    void reset() {
        fleet.load("cpu_live", Fleet.START, Fleet.START.plusHours(2), EVERY, HOSTS, Fleet.Agent.STEADY);
        for (var dashboard : strategies.values()) rollups.refresh(dashboard.view(), Fleet.START, Fleet.START.plusHours(2));
    }

    /**
     * {@code curl -XPOST 'localhost:8080/live/samples?minutes=10'}: the next minutes arrive, after the newest sample
     * (so calling it again moves on rather than repeating them); no refresh runs.
     */
    @PostMapping("/samples")
    long arrive(@RequestParam int minutes) {
        var newest = jdbc.sql("SELECT max(time) FROM cpu_live").query(OffsetDateTime.class).optional();
        var from = newest.map(t -> t.plus(EVERY)).orElse(Fleet.START);
        return fleet.append("cpu_live", from, from.plusMinutes(minutes), EVERY, HOSTS, Fleet.Agent.STEADY);
    }

    /** {@code curl 'localhost:8080/live/minutes?strategy=real-time&from=2026-01-08T01:50Z&to=2026-01-08T02:10Z'} */
    @GetMapping("/minutes")
    List<Point> minutes(@RequestParam String strategy,
                        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
                        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        return explain.statement(pick(strategies, strategy).perMinute(from, to)).query(Point.class).list();
    }

    @GetMapping("/minutes/plan")
    Plan plan(@RequestParam String strategy,
              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        return explain.plan(pick(strategies, strategy).perMinute(from, to));
    }
}
