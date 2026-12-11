package com.engineeringwithspringboot.cassandra.consistency;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;
import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.ONE;

import com.engineeringwithspringboot.cassandra.support.Cql;
import org.springframework.stereotype.Component;

/**
 * Episode 5 ❌: writes at QUORUM, reads at ONE. A ONE read asks one replica and compares nothing, so it never
 * notices, let alone repairs, a stale copy: a node that missed writes beyond the hint window stays stale (and is
 * served from) until a full repair.
 */
@Component("read-one")
class ReadOne extends DisplayNames {

    ReadOne(Cql cql) {
        super(cql, QUORUM, ONE);
    }
}
