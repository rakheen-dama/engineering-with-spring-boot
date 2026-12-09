package com.engineeringwithspringboot.postgres.retention;

import static com.engineeringwithspringboot.postgres.web.Strategies.pick;

import com.engineeringwithspringboot.postgres.db.Explain;
import com.engineeringwithspringboot.postgres.db.Plan;
import com.engineeringwithspringboot.postgres.db.Query;
import java.time.YearMonth;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/events")
class RetentionController {

    /** What removing the month cost, as Postgres reports it. */
    record Cost(long walBytes, long bytesBefore, long bytesAfter, long rowsLeft) {
    }

    private final Map<String, Retention> strategies;
    private final EventsData data;
    private final JdbcClient jdbc;
    private final Explain explain;

    RetentionController(Map<String, Retention> strategies, EventsData data, JdbcClient jdbc, Explain explain) {
        this.strategies = strategies;
        this.data = data;
        this.jdbc = jdbc;
        this.explain = explain;
    }

    @PutMapping("/reset")
    void reset() {
        data.reset();
    }

    /** {@code curl -XPOST 'localhost:8080/events/retention?keepFrom=2026-02&strategy=partition-drop'} */
    @PostMapping("/retention")
    Cost removeBefore(@RequestParam YearMonth keepFrom, @RequestParam String strategy) {
        var retention = pick(strategies, strategy);
        long sizeBefore = size(jdbc, retention.table());
        long before = walPosition();
        retention.removeBefore(keepFrom);
        long walBytes = walPosition() - before;
        return new Cost(walBytes, sizeBefore, size(jdbc, retention.table()),
                jdbc.sql("SELECT count(*) FROM " + retention.table()).query(Long.class).single());
    }

    /** {@code curl 'localhost:8080/events/june/plan?strategy=partition-drop'}: which partitions a June query reads. */
    @GetMapping("/june/plan")
    Plan june(@RequestParam String strategy) {
        return explain.plan(Query.of("SELECT count(*) FROM %s WHERE created_at >= '2026-06-01 00:00+00'"
                .formatted(pick(strategies, strategy).table())));
    }

    private long walPosition() {
        return jdbc.sql("SELECT pg_wal_lsn_diff(pg_current_wal_insert_lsn(), '0/0')::bigint").query(Long.class).single();
    }

    /**
     * Bytes on disk for the table and its indexes, or for all its partitions and theirs. (A partitioned table
     * has no storage of its own; pg_partition_tree lists nothing for a table that is not partitioned.)
     */
    static long size(JdbcClient jdbc, String table) {
        return jdbc.sql("""
                        SELECT coalesce((SELECT sum(pg_total_relation_size(relid)) FROM pg_partition_tree(t.oid)),
                                        pg_total_relation_size(t.oid))::bigint
                        FROM (SELECT ?::regclass::oid AS oid) AS t
                        """)
                .param(table).query(Long.class).single();
    }
}
