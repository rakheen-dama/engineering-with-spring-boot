package com.engineeringwithspringboot.topk.counter.consume;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Episode 4: views are summed in memory by (video, minute) for a flush interval, then written as one transaction
 * per shard. A popular video's thousand views in a second become one row update; the rows written per second follow
 * the number of distinct videos viewed, not the number of views.
 */
public final class BatchedIngest implements Ingest {

    private final Shards shards;
    private final Duration interval;
    private final int maxViews;
    private final Map<Integer, Map<Copy, Deltas>> pending = new HashMap<>();
    private final Map<Integer, Map<Integer, Long>> offsets = new HashMap<>();
    private long pendingViews;
    private long lastFlush = System.nanoTime();

    public BatchedIngest(Shards shards, Duration interval, int maxViews) {
        this.shards = shards;
        this.interval = interval;
        this.maxViews = maxViews;
    }

    @Override
    public List<Flush> add(List<Polled> views) {
        for (var v : views) {
            int shard = shards.of(v.partition());
            pending.computeIfAbsent(shard, s -> new LinkedHashMap<>()).computeIfAbsent(v.copy(), c -> new Deltas())
                    .add(v.key(), 1);
            offsets.computeIfAbsent(shard, s -> new HashMap<>()).put(v.partition(), v.offset() + 1);
            pendingViews++;
        }
        boolean due = System.nanoTime() - lastFlush >= interval.toNanos() || pendingViews >= maxViews;
        return due ? drain() : List.of();
    }

    @Override
    public List<Flush> drain() {
        var flushes = new ArrayList<Flush>();
        pending.forEach((shard, byCopy) -> flushes.add(new Flush(shard, byCopy, offsets.get(shard))));
        reset();
        return flushes;
    }

    @Override
    public boolean idle() {
        return pending.isEmpty();
    }

    @Override
    public void reset() {
        pending.clear();
        offsets.clear();
        pendingViews = 0;
        lastFlush = System.nanoTime();
    }
}
