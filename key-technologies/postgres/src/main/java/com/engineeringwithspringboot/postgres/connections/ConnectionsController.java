package com.engineeringwithspringboot.postgres.connections;

import static com.engineeringwithspringboot.postgres.web.Strategies.pick;

import java.sql.SQLException;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/connections")
class ConnectionsController {

    private final Map<String, Connections> strategies;

    ConnectionsController(Map<String, Connections> strategies) {
        this.strategies = strategies;
    }

    /**
     * A request whose query takes {@code ms} milliseconds ({@code pg_sleep}): the stand-in for a report query,
     * so that a burst of requests holds a burst of connections. Returns the server process that ran it.
     * {@code curl 'localhost:8080/connections/slow-query?ms=200&strategy=pooled'}
     */
    @GetMapping("/slow-query")
    Map<String, Integer> slowQuery(@RequestParam(defaultValue = "200") int ms, @RequestParam String strategy)
            throws SQLException {
        int pid = pick(strategies, strategy).with(connection -> {
            try (var statement = connection.prepareStatement("SELECT pg_backend_pid() FROM pg_sleep(? / 1000.0)")) {
                statement.setInt(1, ms);
                try (var rows = statement.executeQuery()) {
                    rows.next();
                    return rows.getInt(1);
                }
            }
        });
        return Map.of("backendPid", pid);
    }
}
