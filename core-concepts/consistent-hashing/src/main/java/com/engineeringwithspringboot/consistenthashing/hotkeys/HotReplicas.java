package com.engineeringwithspringboot.consistenthashing.hotkeys;

import com.engineeringwithspringboot.consistenthashing.nodes.CacheNodes;
import com.engineeringwithspringboot.consistenthashing.placement.HashRing;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Episode 4, ✅ for reads, ❌ for writes: a hot key is kept on {@code copies} distinct nodes (the next ones
 * clockwise). A read goes to one copy, round-robin; a write must go to every copy.
 */
@Component("hot-replicas")
public class HotReplicas implements Counters {

    private final CacheNodes nodes;
    private final HotSettings hot;
    private final Plain plain;
    private final AtomicInteger nextCopy = new AtomicInteger();

    public HotReplicas(CacheNodes nodes, HotSettings hot, Plain plain) {
        this.nodes = nodes;
        this.hot = hot;
        this.plain = plain;
    }

    @Override
    public void increment(HashRing ring, String counter) {
        if (!hot.isHot(counter)) {
            plain.increment(ring, counter);
            return;
        }
        for (var node : ring.distinctNodes(counter, hot.copies())) nodes.redis(node).incr(counter);
    }

    @Override
    public long count(HashRing ring, String counter) {
        if (!hot.isHot(counter)) return plain.count(ring, counter);
        var copies = ring.distinctNodes(counter, hot.copies());
        var value = nodes.redis(copies.get(Math.floorMod(nextCopy.getAndIncrement(), copies.size()))).get(counter);
        return value == null ? 0 : Long.parseLong(value);
    }
}
