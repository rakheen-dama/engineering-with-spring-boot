package com.engineeringwithspringboot.cassandra.jobs;

import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.datastax.oss.driver.api.core.uuid.Uuids;
import com.engineeringwithspringboot.cassandra.support.Cql;
import java.util.Optional;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;

/**
 * Episode 7: a queue table, one partition per queue, jobs in the order they were added. Taking the oldest job
 * deletes it. In Cassandra a delete is a write: a tombstone that shadows the row, kept for
 * {@code gc_grace_seconds} (10 days by default) and dropped only by a compaction after that. Until then, every
 * read that crosses the deleted rows reads the tombstones too. The strategies differ in where the read starts.
 * One consumer per queue; competing consumers are a different lesson (episode 6's LWT, or Kafka).
 */
public abstract class JobQueue {

    protected final Cql cql;
    private final PreparedStatement insert;
    private final PreparedStatement delete;

    protected JobQueue(Cql cql) {
        this.cql = cql;
        this.insert = cql.prepare("INSERT INTO jobs.queue (queue_id, job_id, payload) VALUES (?, ?, ?)");
        this.delete = cql.prepare("DELETE FROM jobs.queue WHERE queue_id = ? AND job_id = ?");
    }

    public Job enqueue(String queueId, String payload) {
        var id = Uuids.timeBased();
        cql.execute(insert.bind(queueId, id, payload).setConsistencyLevel(QUORUM));
        return new Job(queueId, id.toString(), payload);
    }

    /** The oldest job not yet taken, now taken (deleted); empty if there is none. */
    public abstract Optional<Job> take(String queueId);

    protected void delete(String queueId, java.util.UUID jobId) {
        cql.execute(delete.bind(queueId, jobId).setConsistencyLevel(QUORUM));
    }
}
