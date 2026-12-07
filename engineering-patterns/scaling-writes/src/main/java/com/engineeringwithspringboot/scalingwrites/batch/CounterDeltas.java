package com.engineeringwithspringboot.scalingwrites.batch;

import java.util.HashMap;
import java.util.Map;

/**
 * Many events folded into one change per row: "post 7 +312 likes, +40 views". This is where
 * batching earns its keep: 1,000 likes on 20 posts become 20 UPDATEs, not 1,000.
 *
 * @param likes     post id to likes; for a hot post spread over slots (episode 8), slot rows separately
 * @param views     post id to views
 */
public record CounterDeltas(Map<SlotKey, Long> likes, Map<Long, Long> views) {

    /** A like counter row: the post's own row ({@code slot == NO_SLOT}) or one of its slot rows. */
    public record SlotKey(long postId, int slot) {
        public static final int NO_SLOT = -1;
    }

    public CounterDeltas() {
        this(new HashMap<>(), new HashMap<>());
    }

    public void like(long postId, int slot, long n) {
        likes.merge(new SlotKey(postId, slot), n, Long::sum);
    }

    public void view(long postId, long n) {
        views.merge(postId, n, Long::sum);
    }

    public boolean isEmpty() {
        return likes.isEmpty() && views.isEmpty();
    }

    public long events() {
        return likes.values().stream().mapToLong(Long::longValue).sum()
                + views.values().stream().mapToLong(Long::longValue).sum();
    }
}
