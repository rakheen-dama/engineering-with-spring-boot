package com.engineeringwithspringboot.cassandra.placement;

import com.engineeringwithspringboot.cassandra.support.Cql;
import org.springframework.stereotype.Component;

/**
 * Episode 3: {@code NetworkTopologyStrategy}, two copies in dc1. Walking the ring, it passes over nodes in a rack
 * that already has a copy while some rack has none, so the copies are in different racks and either rack can be
 * lost. The production choice, even with one datacenter.
 */
@Component("network-topology")
class NetworkTopologyProfiles extends Profiles {

    NetworkTopologyProfiles(Cql cql) {
        super(cql, "placement_racks");
    }
}
