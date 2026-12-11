package com.engineeringwithspringboot.consistenthashing.placement;

import java.util.List;
import org.springframework.stereotype.Component;

/** Episode 1 ✅, episode 2 ❌: one point per node. Few keys move, but the arcs are uneven and a leaving node's keys all go to one neighbour. */
@Component("ring")
public class Ring implements Placement {

    @Override
    public Layout layout(List<String> members) {
        return HashRing.of(members, 1);
    }
}
