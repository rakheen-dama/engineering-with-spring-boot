package com.engineeringwithspringboot.consistenthashing.hotkeys;

import com.engineeringwithspringboot.consistenthashing.nodes.CacheNodes;
import com.engineeringwithspringboot.consistenthashing.placement.HashRing;
import org.springframework.stereotype.Component;

/** Episode 4 ❌ for reads and writes: every counter on its owner, hot or not. */
@Component("plain")
public class Plain implements Counters {

    private final CacheNodes nodes;

    public Plain(CacheNodes nodes) {
        this.nodes = nodes;
    }

    @Override
    public void increment(HashRing ring, String counter) {
        nodes.redis(ring.owner(counter)).incr(counter);
    }

    @Override
    public long count(HashRing ring, String counter) {
        var value = nodes.redis(ring.owner(counter)).get(counter);
        return value == null ? 0 : Long.parseLong(value);
    }
}
