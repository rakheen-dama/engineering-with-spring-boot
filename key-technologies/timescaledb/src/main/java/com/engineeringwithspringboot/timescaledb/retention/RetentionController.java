package com.engineeringwithspringboot.timescaledb.retention;

import static com.engineeringwithspringboot.timescaledb.web.Strategies.pick;

import com.engineeringwithspringboot.timescaledb.db.Timescale;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import java.time.Duration;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/retention")
class RetentionController {

    /** What expiring the first week cost, as the database reports it. */
    record Cost(long walBytes, long bytesBefore, long bytesAfter, long samplesLeft, long chunksLeft) {
    }

    private final Map<String, Expiry> strategies;
    private final Fleet fleet;
    private final Timescale timescale;

    RetentionController(Map<String, Expiry> strategies, Fleet fleet, Timescale timescale) {
        this.strategies = strategies;
        this.fleet = fleet;
        this.timescale = timescale;
    }

    /** {@code curl -XPOST 'localhost:8080/retention?strategy=drop-chunks'}: load 14 days, keep the last 7. */
    @PostMapping
    Cost expireFirstWeek(@RequestParam String strategy) {
        var expiry = pick(strategies, strategy);
        fleet.load(expiry.table(), Fleet.START, Fleet.START.plusDays(14), Duration.ofMinutes(1), 8, Fleet.Agent.STEADY);
        long before = timescale.size(expiry.table());
        long wal = timescale.walPosition();
        expiry.expire(Fleet.START.plusDays(7));
        return new Cost(timescale.walPosition() - wal, before, timescale.size(expiry.table()),
                timescale.rows(expiry.table()), timescale.chunks(expiry.table()).size());
    }
}
