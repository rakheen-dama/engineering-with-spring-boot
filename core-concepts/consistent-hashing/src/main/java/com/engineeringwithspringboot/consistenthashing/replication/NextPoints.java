package com.engineeringwithspringboot.consistenthashing.replication;

import com.engineeringwithspringboot.consistenthashing.placement.HashRing;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Episode 5 ❌: the copies go to the next points on the ring. With virtual nodes, the next point often belongs to
 * the same node, so both "copies" of a key can sit on one server.
 */
@Component("next-points")
public class NextPoints implements Replication {

    @Override
    public List<String> replicas(HashRing ring, String key, int copies) {
        return ring.nextPoints(key, copies);
    }
}
