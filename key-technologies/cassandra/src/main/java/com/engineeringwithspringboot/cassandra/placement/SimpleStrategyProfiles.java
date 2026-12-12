package com.engineeringwithspringboot.cassandra.placement;

import com.engineeringwithspringboot.cassandra.support.Cql;
import org.springframework.stereotype.Component;

/**
 * Episode 3 ❌: {@code SimpleStrategy}, replication factor 2. The second copy goes to the next node clockwise on
 * the ring, whatever rack it is in: a key can have both copies in r1, and losing r1 (a switch, a power feed)
 * loses both.
 */
@Component("simple-strategy")
class SimpleStrategyProfiles extends Profiles {

    SimpleStrategyProfiles(Cql cql) {
        super(cql, "placement_simple");
    }
}
