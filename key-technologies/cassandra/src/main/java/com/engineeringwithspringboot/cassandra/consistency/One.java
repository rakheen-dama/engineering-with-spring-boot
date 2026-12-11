package com.engineeringwithspringboot.cassandra.consistency;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.ONE;

import com.engineeringwithspringboot.cassandra.support.Cql;
import org.springframework.stereotype.Component;

/**
 * Episode 4 ❌: write at ONE, read at ONE. Fast, and available while any one copy is up. But 1 + 1 is not more
 * than 3: a write can land on two nodes while the third was away, and a read answered by that third node returns
 * the old name. Nothing in the reply says it is old.
 */
@Component("one")
class One extends DisplayNames {

    One(Cql cql) {
        super(cql, ONE, ONE);
    }
}
