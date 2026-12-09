package com.engineeringwithspringboot.postgres.dm;

import static com.engineeringwithspringboot.postgres.web.Strategies.pick;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/dms")
class DmController {

    record StartThread(long senderId, List<Long> recipientIds, String message) {
    }

    record Counts(long threads, long participants, long messages) {
    }

    private final Map<String, DmThreads> strategies;
    private final JdbcClient jdbc;

    DmController(Map<String, DmThreads> strategies, JdbcClient jdbc) {
        this.strategies = strategies;
        this.jdbc = jdbc;
    }

    /** {@code curl -XPOST 'localhost:8080/dms?strategy=autocommit' -H 'content-type: application/json' -d '{"senderId":1,"recipientIds":[2,999999],"message":"hi"}'} */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Long> start(@RequestParam String strategy, @RequestBody StartThread request) {
        return Map.of("threadId", pick(strategies, strategy).start(request.senderId(), request.recipientIds(), request.message()));
    }

    /** Row counts: after a refused request, did anything stay behind? */
    @GetMapping("/counts")
    Counts counts() {
        return jdbc.sql("""
                        SELECT (SELECT count(*) FROM dm_threads), (SELECT count(*) FROM dm_participants),
                               (SELECT count(*) FROM dm_messages)
                        """)
                .query((rs, _) -> new Counts(rs.getLong(1), rs.getLong(2), rs.getLong(3))).single();
    }
}
