package com.engineeringwithspringboot.cassandra.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.cassandra.CassandraIntegrationTest;
import com.engineeringwithspringboot.cassandra.support.Cql;
import com.engineeringwithspringboot.cassandra.support.Trace;
import java.util.ArrayList;
import java.util.Map;
import com.datastax.oss.driver.api.core.uuid.Uuids;
import com.engineeringwithspringboot.cassandra.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 7: after 1,200 jobs have been taken, taking the next one is still cheap: it reads almost no
 * tombstones. Measured from the trace: "Read N live rows and M tombstone cells", on each replica asked.
 */
@CassandraIntegrationTest
public abstract class JobQueueContractTest {

    static final int ENQUEUED = 1_500, TAKEN = 1_200, MOST_TOMBSTONES = 10;

    @Autowired Map<String, JobQueue> strategies;
    @Autowired Cql cql;
    @Autowired TestClock clock;

    /** Further ahead than any queue's settle time, so every job enqueued so far counts as landed. */
    static final Duration SETTLED = Duration.ofMinutes(1);

    @AfterEach
    void releaseClock() {
        clock.release();
    }

    protected abstract String strategy();

    JobQueue queue() {
        return strategies.get(strategy());
    }

    /**
     * Two producers mint ids in order (early, then later), but the later job's insert lands first. Every job must
     * still be taken, exactly once. A strategy may take "later" before "early" is in ({@code delete-and-scan} does,
     * reading from the head), or wait until both have landed ({@code cursor} does: it reads only ids older than its
     * settle time, and the clock is frozen at the moment both are minted). A cursor that took "later" first would move
     * past "early" and never take it. A job that lands more than the settle time after its id was minted is outside
     * {@code cursor}'s contract (see its javadoc).
     */
    @Test
    void aJobThatLandsAfterALaterOneWasTakenIsStillTaken() {
        var queueId = "q-" + UUID.randomUUID();
        var early = Uuids.timeBased();
        var later = Uuids.timeBased();
        var taken = new ArrayList<String>();
        clock.freeze(Instant.now());   // the moment both are minted: neither has had time to land, however slow this test

        queue().enqueue(queueId, later, "later");
        queue().take(queueId).ifPresent(job -> taken.add(job.payload()));
        queue().enqueue(queueId, early, "early");
        clock.freeze(Instant.now().plus(SETTLED));   // long after both inserts
        for (var job = queue().take(queueId); job.isPresent(); job = queue().take(queueId)) taken.add(job.get().payload());

        assertThat(taken).as("jobs taken, in the order taken").containsExactlyInAnyOrder("early", "later");
    }

    @Test
    void takingTheNextJobReadsAlmostNoTombstones() {
        var queueId = "q-" + UUID.randomUUID();
        var enqueued = new ArrayList<Job>();
        for (int i = 0; i < ENQUEUED; i++) enqueued.add(queue().enqueue(queueId, "job " + i));
        clock.freeze(Instant.now().plus(SETTLED));
        for (int i = 0; i < TAKEN; i++) {
            assertThat(queue().take(queueId)).as("take #%d", i).map(Job::payload).contains("job " + i);
        }

        var traced = cql.traced(() -> queue().take(queueId));
        var trace = Trace.of(cql.session(), traced.executions());

        assertThat(traced.result()).map(Job::jobId).contains(enqueued.get(TAKEN).jobId());
        assertThat(trace.mostTombstonesByOneReplica())
                .as("the most tombstones any one replica read to take job %d, after %d were taken (deleted). %s",
                        TAKEN, TAKEN, trace)
                .isLessThanOrEqualTo(MOST_TOMBSTONES);
    }
}
