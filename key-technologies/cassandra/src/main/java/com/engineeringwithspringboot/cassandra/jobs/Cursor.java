package com.engineeringwithspringboot.cassandra.jobs;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;

import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.datastax.oss.driver.api.core.uuid.Uuids;
import com.engineeringwithspringboot.cassandra.support.Cql;
import java.time.Duration;
import java.time.InstantSource;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Episode 7: remember how far the consumer has got ({@code jobs.cursors}) and read from just after it:
 * {@code WHERE job_id > ?}. Rows are sorted by clustering key in every memtable and SSTable, so a slice that
 * starts after the deleted jobs seeks straight past their tombstones instead of reading them. Jobs are still
 * deleted, so the partition doesn't keep them; their tombstones lie behind the cursor until compaction drops them.
 *
 * <p>A cursor must never pass a job that hasn't landed yet. Ids are minted before the insert, so jobs can land out
 * of id order (two producers, or one slow write), and a job that lands behind the cursor would never be read. So the
 * cursor only reads ids older than {@code ewsb.jobs.settle} (5 s): by then every job minted before has landed, if
 * minting, insert and clock skew between producers take less than that (Cassandra gives up on a write after
 * {@code write_request_timeout}, 2 s). The price is that a job waits that long before it can be taken.
 */
@Component("cursor")
class Cursor extends JobQueue {

    private final InstantSource clock;
    private final Duration settle;
    private final PreparedStatement cursor;
    private final PreparedStatement next;
    private final PreparedStatement first;
    private final PreparedStatement advance;

    Cursor(Cql cql, InstantSource clock, @Value("${ewsb.jobs.settle:5s}") Duration settle) {
        super(cql);
        this.clock = clock;
        this.settle = settle;
        this.cursor = cql.prepare("SELECT done_through FROM jobs.cursors WHERE queue_id = ?");
        this.next = cql.prepare("SELECT job_id, payload FROM jobs.queue"
                + " WHERE queue_id = ? AND job_id > ? AND job_id <= ? LIMIT 1");
        this.first = cql.prepare("SELECT job_id, payload FROM jobs.queue WHERE queue_id = ? AND job_id <= ? LIMIT 1");
        this.advance = cql.prepare("UPDATE jobs.cursors SET done_through = ? WHERE queue_id = ?");
    }

    @Override
    public Optional<Job> take(String queueId) {
        var settled = Uuids.endOf(clock.instant().minus(settle).toEpochMilli());   // the newest id that has surely landed
        var done = cql.execute(cursor.bind(queueId).setConsistencyLevel(QUORUM)).one();
        var row = done == null || done.isNull("done_through")
                ? cql.execute(first.bind(queueId, settled).setConsistencyLevel(QUORUM)).one()
                : cql.execute(next.bind(queueId, done.getUuid("done_through"), settled).setConsistencyLevel(QUORUM)).one();
        if (row == null) return Optional.empty();
        UUID jobId = row.getUuid("job_id");
        cql.execute(advance.bind(jobId, queueId).setConsistencyLevel(QUORUM));
        delete(queueId, jobId);
        return Optional.of(new Job(queueId, jobId.toString(), row.getString("payload")));
    }
}
