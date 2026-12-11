package com.engineeringwithspringboot.consistenthashing.hotkeys;

import com.engineeringwithspringboot.consistenthashing.nodes.CacheNodes;
import com.engineeringwithspringboot.consistenthashing.placement.HashRing;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Episode 4, ✅ for writes, ❌ for reads: a hot counter is split into {@code salts} sub-keys
 * ({@code likes:headliner#0} .. {@code #15}) that hash to different nodes. A write adds to one of them,
 * round-robin; a read must fetch them all and add them up. Works only for values you can add up.
 */
@Component("hot-salted")
public class HotSalted implements Counters {

    private final CacheNodes nodes;
    private final HotSettings hot;
    private final Plain plain;
    private final AtomicInteger nextSalt = new AtomicInteger();

    public HotSalted(CacheNodes nodes, HotSettings hot, Plain plain) {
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
        var salted = counter + "#" + Math.floorMod(nextSalt.getAndIncrement(), hot.salts());
        nodes.redis(ring.owner(salted)).incr(salted);
    }

    @Override
    public long count(HashRing ring, String counter) {
        if (!hot.isHot(counter)) return plain.count(ring, counter);
        long total = 0;
        for (int salt = 0; salt < hot.salts(); salt++) {
            var salted = counter + "#" + salt;
            var value = nodes.redis(ring.owner(salted)).get(salted);
            if (value != null) total += Long.parseLong(value);
        }
        return total;
    }
}
