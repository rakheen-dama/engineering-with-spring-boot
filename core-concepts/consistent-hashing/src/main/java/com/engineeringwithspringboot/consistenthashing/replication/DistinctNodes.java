package com.engineeringwithspringboot.consistenthashing.replication;

import com.engineeringwithspringboot.consistenthashing.placement.HashRing;
import java.util.List;
import org.springframework.stereotype.Component;

/** Episode 5 ✅: walk clockwise and skip points of nodes already chosen (Dynamo's preference list). */
@Component("distinct-nodes")
public class DistinctNodes implements Replication {

    @Override
    public List<String> replicas(HashRing ring, String key, int copies) {
        return ring.distinctNodes(key, copies);
    }
}
