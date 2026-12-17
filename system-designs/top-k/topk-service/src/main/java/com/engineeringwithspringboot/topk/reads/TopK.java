package com.engineeringwithspringboot.topk.reads;

import java.time.Instant;
import java.util.List;

/**
 * A window's top K as served: the window's bounds and when it was computed ({@code asOf}), so a reader can tell a
 * stale answer from a fresh one (episode 3). Same shape as counter-service's snapshots and its internal top-k.
 */
public record TopK(String window, Instant start, Instant end, Instant asOf, List<Entry> videos) {

    public record Entry(String videoId, long views) {
    }

    TopK first(int k) {
        return new TopK(window, start, end, asOf, videos.subList(0, Math.min(k, videos.size())));
    }
}
