package com.engineeringwithspringboot.consistenthashing.placement;

import java.util.List;

/**
 * A way to spread keys over nodes. Each option is a bean named by its {@code ?strategy=} key.
 * Episodes 1-3 compare them when the membership changes.
 */
public interface Placement {

    Layout layout(List<String> members);

    /**
     * The layout after the membership changed. Most options recompute it from the new member list; a slot table
     * starts from the current one and hands over as few slots as it can.
     */
    default Layout resize(Layout current, List<String> members) {
        return layout(members);
    }
}
