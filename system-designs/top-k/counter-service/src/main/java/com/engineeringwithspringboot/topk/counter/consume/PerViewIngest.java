package com.engineeringwithspringboot.topk.counter.consume;

import java.util.List;
import java.util.Map;

/**
 * ❌ Episode 4: every view is its own write, as in the source's first design. Correct, and one row write (plus a
 * transaction) per view: at YouTube's ~700k views/s that is ~700k row writes a second, whatever the shards.
 */
public final class PerViewIngest implements Ingest {

    private final Shards shards;

    public PerViewIngest(Shards shards) {
        this.shards = shards;
    }

    @Override
    public List<Flush> add(List<Polled> views) {
        return views.stream().map(v -> {
            var deltas = new Deltas();
            deltas.add(v.key(), 1);
            return new Flush(shards.of(v.partition()), Map.of(v.copy(), deltas), Map.of(v.partition(), v.offset() + 1));
        }).toList();
    }

    @Override
    public List<Flush> drain() {
        return List.of();
    }

    @Override
    public void reset() {
    }

    @Override
    public boolean idle() {
        return true;
    }
}
