package com.engineeringwithspringboot.timescaledb.monitoring;

import static com.engineeringwithspringboot.timescaledb.web.Strategies.pick;

import com.engineeringwithspringboot.timescaledb.db.Explain;
import com.engineeringwithspringboot.timescaledb.db.Jobs;
import com.engineeringwithspringboot.timescaledb.db.Plan;
import com.engineeringwithspringboot.timescaledb.db.Timescale;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import com.engineeringwithspringboot.timescaledb.fleet.Sample;
import com.engineeringwithspringboot.timescaledb.rollup.Point;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/monitoring")
class MonitoringController {

    static final Duration EVERY = Duration.ofSeconds(10);
    static final int HOSTS = 4;

    private final Map<String, Monitoring> strategies;
    private final Fleet fleet;
    private final Explain explain;
    private final Timescale timescale;
    private final Jobs jobs;

    MonitoringController(Map<String, Monitoring> strategies, Fleet fleet, Explain explain, Timescale timescale,
                         Jobs jobs) {
        this.strategies = strategies;
        this.fleet = fleet;
        this.explain = explain;
        this.timescale = timescale;
        this.jobs = jobs;
    }

    /**
     * Replays {@code days} days from {@code from}: each day the agents' samples arrive, then the jobs run at its
     * end, as they would have. Returns when the month ends. The strategy's scheduled policies (under bootRun) are
     * held meanwhile, so they can't refresh or expire the same tables against the wall clock in the middle of it.
     */
    OffsetDateTime replay(String strategy, OffsetDateTime from, int days) {
        var monitoring = pick(strategies, strategy);
        return jobs.held(monitoring.tables(), () -> {
            monitoring.clear();
            var day = from;
            for (int i = 0; i < days; i++, day = day.plusDays(1)) {
                fleet.append(monitoring.raw(), day, day.plusDays(1), EVERY, HOSTS, Fleet.Agent.SHEDDING);
                monitoring.maintain(day.plusDays(1));
            }
            return day;
        });
    }

    /** {@code curl -XPUT 'localhost:8080/monitoring/reset?strategy=tiered&days=30'}: the month up to today (UTC). */
    @PutMapping("/reset")
    OffsetDateTime reset(@RequestParam String strategy, @RequestParam(defaultValue = "30") int days) {
        var today = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.DAYS);
        return replay(strategy, today.minusDays(days), days);
    }

    /** What the agents post (k6: load-tests/timescaledb/ingest.js). */
    @PostMapping("/samples")
    int ingest(@RequestParam String strategy, @RequestBody List<Sample> samples) {
        return fleet.insert(pick(strategies, strategy).raw(), samples);
    }

    /** {@code curl 'localhost:8080/monitoring/chart?strategy=tiered&from=...&to=...'} */
    @GetMapping("/chart")
    List<Point> chart(@RequestParam String strategy,
                      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
                      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        return explain.statement(pick(strategies, strategy).chart(from, to)).query(Point.class).list();
    }

    @GetMapping("/chart/plan")
    Plan plan(@RequestParam String strategy,
              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        return explain.plan(pick(strategies, strategy).chart(from, to));
    }

    /** Bytes on disk per table, as {@code hypertable_size} reports them (a rollup's materialization hypertable). */
    @GetMapping("/footprint")
    Map<String, Long> footprint(@RequestParam String strategy) {
        var bytes = new java.util.LinkedHashMap<String, Long>();
        for (var table : pick(strategies, strategy).tables()) bytes.put(table, timescale.size(table));
        return bytes;
    }
}
