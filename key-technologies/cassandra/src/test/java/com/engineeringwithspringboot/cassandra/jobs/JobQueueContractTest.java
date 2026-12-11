package com.engineeringwithspringboot.cassandra.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.cassandra.CassandraIntegrationTest;
import com.engineeringwithspringboot.cassandra.support.Cql;
import com.engineeringwithspringboot.cassandra.support.Trace;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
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

    protected abstract String strategy();

    JobQueue queue() {
        return strategies.get(strategy());
    }

    @Test
    void takingTheNextJobReadsAlmostNoTombstones() {
        var queueId = "q-" + UUID.randomUUID();
        var enqueued = new ArrayList<Job>();
        for (int i = 0; i < ENQUEUED; i++) enqueued.add(queue().enqueue(queueId, "job " + i));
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
