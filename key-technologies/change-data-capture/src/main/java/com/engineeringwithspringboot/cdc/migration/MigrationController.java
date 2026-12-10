package com.engineeringwithspringboot.cdc.migration;

import com.engineeringwithspringboot.cdc.Target;
import com.engineeringwithspringboot.cdc.web.Strategies;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

/** Episode 5. {@code ?strategy=} is copy-then-stream or stream-first. */
@RestController
@RequestMapping("/migration")
class MigrationController {

    private final Map<String, Migration> strategies;
    private final JdbcClient source;
    private final Target target;

    MigrationController(Map<String, Migration> strategies, JdbcClient source, Target target) {
        this.strategies = strategies;
        this.source = source;
        this.target = target;
    }

    @PostMapping("/start")
    void start(@RequestParam String strategy) {
        Strategies.pick(strategies, strategy).start();
    }

    @PostMapping("/reset")
    void reset(@RequestParam String strategy) {
        Strategies.pick(strategies, strategy).reset();
    }

    /** Row counts on both sides and which rows differ: none means the new database has caught up. */
    @GetMapping("/diff")
    Map<String, Object> diff() {
        var old = RowHashes.of(source);
        var copy = RowHashes.of(target.shopV2());
        return Map.of("source", old.size(), "shop_v2", copy.size(), "rowsThatDiffer", RowHashes.differences(old, copy));
    }
}
