package com.engineeringwithspringboot.consistenthashing.replication;

import com.engineeringwithspringboot.consistenthashing.placement.HashRing;
import java.util.List;

/** Episode 5: which nodes hold the copies of a key, walking clockwise from it on a ring with virtual nodes. */
public interface Replication {

    List<String> replicas(HashRing ring, String key, int copies);
}
