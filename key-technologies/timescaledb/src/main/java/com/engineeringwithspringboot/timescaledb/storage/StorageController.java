package com.engineeringwithspringboot.timescaledb.storage;

import static com.engineeringwithspringboot.timescaledb.web.Strategies.pick;

import com.engineeringwithspringboot.timescaledb.db.Timescale;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import java.time.Duration;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/storage")
class StorageController {

    /** What the table costs on disk, as TimescaleDB reports it ({@code hypertable_size}). */
    record Footprint(long samples, long bytes, double bytesPerSample) {
    }

    private final Map<String, Storage> strategies;
    private final Fleet fleet;
    private final Timescale timescale;

    StorageController(Map<String, Storage> strategies, Fleet fleet, Timescale timescale) {
        this.strategies = strategies;
        this.fleet = fleet;
        this.timescale = timescale;
    }

    /** {@code curl -XPUT 'localhost:8080/storage/reset?strategy=columnstore'}: three days, then seal them all. */
    @PutMapping("/reset")
    Footprint reset(@RequestParam String strategy) {
        var storage = pick(strategies, strategy);
        fleet.load(storage.table(), Fleet.START, Fleet.START.plusDays(3), Duration.ofSeconds(10), 8, Fleet.Agent.STEADY);
        storage.seal(Fleet.START.plusDays(3));
        return footprint(strategy);
    }

    @GetMapping("/footprint")
    Footprint footprint(@RequestParam String strategy) {
        var table = pick(strategies, strategy).table();
        long samples = timescale.rows(table);
        long bytes = timescale.size(table);
        return new Footprint(samples, bytes, samples == 0 ? 0 : (double) bytes / samples);
    }
}
