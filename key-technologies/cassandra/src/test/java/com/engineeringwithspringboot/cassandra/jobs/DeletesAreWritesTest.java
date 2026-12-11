package com.engineeringwithspringboot.cassandra.jobs;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.ONE;
import static org.assertj.core.api.Assertions.assertThat;

import com.datastax.oss.driver.api.core.cql.SimpleStatement;
import com.engineeringwithspringboot.cassandra.CassandraIntegrationTest;
import com.engineeringwithspringboot.cassandra.support.CassandraCluster;
import com.engineeringwithspringboot.cassandra.support.Cql;
import com.engineeringwithspringboot.cassandra.support.Nodes;
import com.engineeringwithspringboot.cassandra.support.Trace;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 7, the storage engine underneath: a write goes to the commit log and the memtable; a flush turns the
 * memtable into an immutable SSTable. Deleting the job writes a tombstone; flushed, it is a second SSTable. A read
 * of the job's queue merges both (and the memtable) and finds a tombstone, not the job: nothing was erased.
 */
@CassandraIntegrationTest
class DeletesAreWritesTest {

    @Autowired Map<String, JobQueue> strategies;
    @Autowired Cql cql;
    @Autowired Nodes nodes;
    @Autowired CassandraCluster cluster;

    @Test
    void aDeleteIsAnotherSstableThatTheReadMerges() {
        var queueId = "q-" + UUID.randomUUID();
        var queue = strategies.get("delete-and-scan");
        queue.enqueue(queueId, "job 0");
        Nodes.names().forEach(n -> cluster.nodetool(n, "flush", "jobs", "queue"));
        assertThat(queue.take(queueId)).isPresent();
        Nodes.names().forEach(n -> cluster.nodetool(n, "flush", "jobs", "queue"));

        var traced = cql.traced(() -> cql.execute(SimpleStatement.newInstance(
                        "SELECT job_id FROM jobs.queue WHERE queue_id = ?", queueId)
                .setConsistencyLevel(ONE).setNode(nodes.named("cassandra-1"))).all());
        var trace = Trace.of(cql.session(), traced.executions());

        assertThat(traced.result()).as("the queue's rows").isEmpty();
        assertThat(trace.mostSstablesMerged()).as("SSTables the read merged: the insert and the delete. %s", trace)
                .isEqualTo(2);
        assertThat(trace.mostTombstonesByOneReplica()).as("tombstones read by a replica. %s", trace).isEqualTo(1);
    }
}
