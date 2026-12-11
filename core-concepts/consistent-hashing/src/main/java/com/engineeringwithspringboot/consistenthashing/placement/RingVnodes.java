package com.engineeringwithspringboot.consistenthashing.placement;

import java.util.List;
import org.springframework.stereotype.Component;

/** Episode 2 ✅, episode 3 ❌: 128 points (virtual nodes) per node. Even to within a few percent, not exactly. */
@Component("ring-vnodes")
public class RingVnodes implements Placement {

    public static final int POINTS_PER_NODE = 128;

    @Override
    public Layout layout(List<String> members) {
        return HashRing.of(members, POINTS_PER_NODE);
    }
}
