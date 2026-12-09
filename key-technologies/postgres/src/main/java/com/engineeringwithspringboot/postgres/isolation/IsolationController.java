package com.engineeringwithspringboot.postgres.isolation;

import static com.engineeringwithspringboot.postgres.web.Strategies.pick;

import java.sql.SQLException;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** {@code curl 'localhost:8080/isolation/phantom-read?strategy=repeatable-read'} */
@RestController
@RequestMapping("/isolation")
class IsolationController {

    private final Map<String, Isolation> levels;
    private final Anomalies anomalies;

    IsolationController(Map<String, Isolation> levels, Anomalies anomalies) {
        this.levels = levels;
        this.anomalies = anomalies;
    }

    @GetMapping("/non-repeatable-read")
    Anomalies.Reads nonRepeatableRead(@RequestParam String strategy) throws SQLException {
        return anomalies.nonRepeatableRead(pick(levels, strategy).level());
    }

    @GetMapping("/phantom-read")
    Anomalies.Reads phantomRead(@RequestParam String strategy) throws SQLException {
        return anomalies.phantomRead(pick(levels, strategy).level());
    }

    @GetMapping("/write-skew")
    Anomalies.WriteSkew writeSkew(@RequestParam String strategy) throws SQLException {
        return anomalies.writeSkew(pick(levels, strategy).level());
    }
}
