package com.engineeringwithspringboot.cassandra.consistency;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;


import com.engineeringwithspringboot.cassandra.support.Cql;
import org.springframework.stereotype.Component;

/**
 * Episode 5: writes and reads at QUORUM. The coordinator asks one replica for the data and another for a digest;
 * when they differ ("Digest mismatch" in the trace) it reads both in full, answers with the newest, and sends the
 * stale replica the newer data before replying (blocking read repair, the table default). Reading heals.
 */
@Component("read-quorum")
class ReadQuorum extends DisplayNames {

    ReadQuorum(Cql cql) {
        super(cql, QUORUM, QUORUM);
    }
}
