package com.engineeringwithspringboot.postgres.replication;

import static com.engineeringwithspringboot.postgres.web.Strategies.pick;

import com.engineeringwithspringboot.postgres.Replica;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

@RestController
class ReplicationController {

    private final Map<String, ProfileReads> profiles;
    private final Map<String, Ledger> ledgers;
    private final JdbcClient primary;
    private final Replica replica;

    ReplicationController(Map<String, ProfileReads> profiles, Map<String, Ledger> ledgers, JdbcClient primary, Replica replica) {
        this.profiles = profiles;
        this.ledgers = ledgers;
        this.primary = primary;
        this.replica = replica;
    }

    /** {@code curl -XPUT 'localhost:8080/profiles/1/bio?strategy=lsn-check' -H 'content-type: text/plain' -d 'hello'}: returns the token. */
    @PutMapping("/profiles/{userId}/bio")
    Map<String, String> updateBio(@PathVariable long userId, @RequestParam String strategy, @RequestBody String bio) {
        return Map.of("token", pick(profiles, strategy).updateBio(userId, bio));
    }

    /** {@code curl 'localhost:8080/profiles/1/bio?strategy=lsn-check&token=0/3000060'} */
    @GetMapping("/profiles/{userId}/bio")
    ProfileReads.Profile readBio(@PathVariable long userId, @RequestParam String strategy,
                                 @RequestParam(required = false) String token) {
        return pick(profiles, strategy).read(userId, token);
    }

    /** {@code curl -XPOST 'localhost:8080/payments?amountCents=1000&strategy=sync'} */
    @PostMapping("/payments")
    Map<String, Long> pay(@RequestParam long amountCents, @RequestParam String strategy) {
        return Map.of("id", pick(ledgers, strategy).record(amountCents));
    }

    /** What the primary says about its standbys: sent, flushed and replayed positions, and sync state. */
    @GetMapping("/replication")
    List<Map<String, Object>> status() {
        return primary.sql("""
                SELECT application_name, state, sync_state, sent_lsn::text, flush_lsn::text, replay_lsn::text,
                       pg_current_wal_lsn()::text AS primary_lsn
                FROM pg_stat_replication
                """).query().listOfRows();
    }

    /** Episode 9's demo knob: stop (or restart) the standby applying WAL. It still receives and flushes it. */
    @PostMapping("/replication/replay/{action}")
    void replay(@PathVariable String action) {
        var function = switch (action) {
            case "pause" -> "pg_wal_replay_pause";
            case "resume" -> "pg_wal_replay_resume";
            default -> throw new IllegalArgumentException("pause or resume, not " + action);
        };
        replica.jdbc().sql("SELECT " + function + "()").query().singleValue();
    }
}
