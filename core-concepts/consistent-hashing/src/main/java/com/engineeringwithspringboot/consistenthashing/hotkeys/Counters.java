package com.engineeringwithspringboot.consistenthashing.hotkeys;

import com.engineeringwithspringboot.consistenthashing.placement.HashRing;

/**
 * Episode 4: counters (likes on an event page) on the cache nodes, placed by a ring with virtual nodes.
 * The ring spreads keys evenly; these options decide what happens when one key gets most of the traffic.
 */
public interface Counters {

    void increment(HashRing ring, String counter);

    long count(HashRing ring, String counter);
}
