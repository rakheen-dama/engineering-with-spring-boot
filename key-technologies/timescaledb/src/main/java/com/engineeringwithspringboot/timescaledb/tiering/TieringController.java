package com.engineeringwithspringboot.timescaledb.tiering;

import static com.engineeringwithspringboot.timescaledb.web.Strategies.pick;

import com.engineeringwithspringboot.timescaledb.db.Retention;
import com.engineeringwithspringboot.timescaledb.db.Rollups;
import com.engineeringwithspringboot.timescaledb.db.Timescale;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import java.time.Duration;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/tiering")
class TieringController {

    static final Duration EVERY = Duration.ofMinutes(1);
    static final int HOSTS = 8;

    record Rows(long raw, long hourly) {
    }

    private final Map<String, RollupRefresh> strategies;
    private final Fleet fleet;
    private final Rollups rollups;
    private final Retention retention;
    private final Timescale timescale;

    TieringController(Map<String, RollupRefresh> strategies, Fleet fleet, Rollups rollups, Retention retention,
                      Timescale timescale) {
        this.strategies = strategies;
        this.fleet = fleet;
        this.rollups = rollups;
        this.retention = retention;
        this.timescale = timescale;
    }

    /**
     * {@code curl -XPOST 'localhost:8080/tiering?strategy=refresh-recent'}: fourteen days rolled up; the first week's
     * raw chunks expire; a fifteenth day arrives; the refresh job runs.
     */
    @PostMapping
    Rows run(@RequestParam String strategy) {
        var refresh = pick(strategies, strategy);
        var keptFrom = Fleet.START.plusDays(7);
        fleet.load("cpu_tier", Fleet.START, Fleet.START.plusDays(14), EVERY, HOSTS, Fleet.Agent.STEADY);
        rollups.refresh("cpu_tier_1h", null, null);
        retention.dropChunks("cpu_tier", keptFrom);
        fleet.append("cpu_tier", Fleet.START.plusDays(14), Fleet.START.plusDays(15), EVERY, HOSTS, Fleet.Agent.STEADY);
        refresh.refresh(keptFrom);
        return new Rows(timescale.rows("cpu_tier"), timescale.rows("cpu_tier_1h"));
    }
}
