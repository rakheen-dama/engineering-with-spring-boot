package com.engineeringwithspringboot.topk.counter.consume;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.UnaryOperator;

/** Views to add, summed by (video, minute): one view each with per-view ingest, many with batched ingest. */
public final class Deltas {

    /** A video in one bucket of some grain (hour, day, month, or {@link Instant#EPOCH} for all time). */
    public record Bucketed(String videoId, Instant bucket) {
    }

    private final Map<Key, Long> counts = new LinkedHashMap<>();
    private long views;

    public void add(Key key, long n) {
        counts.merge(key, n, Long::sum);
        views += n;
    }

    public void addAll(Deltas other) {
        other.counts.forEach(this::add);
    }

    public long views() {
        return views;
    }

    public boolean isEmpty() {
        return counts.isEmpty();
    }

    public Map<Key, Long> byMinute() {
        return counts;
    }

    /** The same views summed by a coarser grain. */
    public Map<Bucketed, Long> by(UnaryOperator<Instant> grain) {
        var rolled = new HashMap<Bucketed, Long>();
        counts.forEach((key, n) -> rolled.merge(new Bucketed(key.videoId(), grain.apply(key.minute())), n, Long::sum));
        return rolled;
    }
}
