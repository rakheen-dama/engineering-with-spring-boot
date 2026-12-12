package com.engineeringwithspringboot.cassandra.jobs;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;

import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.engineeringwithspringboot.cassandra.support.Cql;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Episode 7 ❌: "SELECT the first row, then DELETE it". It reads like a queue, but the first live row sits behind
 * every job taken so far: each replica reads through all their tombstones to find it. The 1,000th take reads about
 * 1,000 tombstones per replica (Cassandra logs a warning from {@code tombstone_warn_threshold}, 1,000) and at
 * {@code tombstone_failure_threshold} (100,000) the read is refused. Compaction won't help for 10 days.
 */
@Component("delete-and-scan")
class DeleteAndScan extends JobQueue {

    private final PreparedStatement head;

    DeleteAndScan(Cql cql) {
        super(cql);
        this.head = cql.prepare("SELECT job_id, payload FROM jobs.queue WHERE queue_id = ? LIMIT 1");
    }

    @Override
    public Optional<Job> take(String queueId) {
        var row = cql.execute(head.bind(queueId).setConsistencyLevel(QUORUM)).one();
        if (row == null) return Optional.empty();
        delete(queueId, row.getUuid("job_id"));
        return Optional.of(new Job(queueId, row.getUuid("job_id").toString(), row.getString("payload")));
    }
}
