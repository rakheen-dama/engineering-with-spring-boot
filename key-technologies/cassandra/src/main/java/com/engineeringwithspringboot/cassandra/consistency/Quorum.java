package com.engineeringwithspringboot.cassandra.consistency;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;

import com.engineeringwithspringboot.cassandra.support.Cql;
import org.springframework.stereotype.Component;

/**
 * Episode 4: write at QUORUM, read at QUORUM. Two of three copies on each side, so every read meets at least one
 * copy of the latest write; the newer write timestamp wins, and the stale copy is repaired on the way (episode 5).
 * The price: with two of the three nodes down, both writes and reads are refused (Unavailable).
 */
@Component("quorum")
class Quorum extends DisplayNames {

    Quorum(Cql cql) {
        super(cql, QUORUM, QUORUM);
    }
}
