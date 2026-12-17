package com.engineeringwithspringboot.topk.counter.store;

import com.engineeringwithspringboot.topk.counter.consume.Flush;
import com.engineeringwithspringboot.topk.counter.window.Ranked;
import com.engineeringwithspringboot.topk.counter.window.Window;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Exact counts in the shard databases. A flush is one transaction on its shard: the rolling hour's rows (which lock
 * the slide first), the window layout's rows and, with offsets in the database (episode 5), the partitions' new
 * positions. A crash anywhere before the commit leaves none of it.
 */
public final class ExactCounts implements Counts {

    private final ShardDatabases shards;
    private final WindowLayout layout;
    private final RollingHour rollingHour;
    private final boolean offsetsHere;
    private final String topic;
    private final ReentrantLock preparing = new ReentrantLock();

    public ExactCounts(ShardDatabases shards, WindowLayout layout, RollingHour rollingHour, boolean offsetsHere,
                       String topic) {
        this.shards = shards;
        this.layout = layout;
        this.rollingHour = rollingHour;
        this.offsetsHere = offsetsHere;
        this.topic = topic;
    }

    @Override
    public long write(Flush flush) {
        var shard = shards.get(flush.shard());
        return shard.tx().execute(status -> {
            long rows = rollingHour.write(shard.db(), flush.deltas());
            rows += layout.write(shard.db(), flush.deltas());
            if (offsetsHere) {
                storePositions(shard, flush.offsets());
            }
            return rows;
        });
    }

    private void storePositions(ShardDatabases.Shard shard, Map<Integer, Long> offsets) {
        shard.db().sql("""
                INSERT INTO offsets (topic, partition, next_offset)
                SELECT ?, * FROM unnest(?::int[], ?::bigint[])
                ON CONFLICT (topic, partition) DO UPDATE SET next_offset = excluded.next_offset""")
                .params(topic, offsets.keySet().toArray(Integer[]::new), offsets.values().toArray(Long[]::new))
                .update();
    }

    @Override
    public Map<Integer, Long> positions(Collection<Integer> partitions) {
        var positions = new HashMap<Integer, Long>();
        for (var shard : shards.all()) {
            shard.db().sql("SELECT partition, next_offset FROM offsets WHERE topic = ?").params(topic)
                    .query(rs -> {
                        positions.put(rs.getInt(1), rs.getLong(2));
                    });
        }
        positions.keySet().retainAll(partitions);
        return positions;
    }

    @Override
    public void prepare(Instant now) {
        preparing.lock();
        try {
            for (var shard : shards.all()) {
                layout.prepare(shard.db(), now);
                shard.tx().executeWithoutResult(status -> rollingHour.prepare(shard.db(), now));
            }
        } finally {
            preparing.unlock();
        }
    }

    @Override
    public List<Window> windows() {
        return List.of(Window.values());
    }

    @Override
    public List<Ranked> top(Window window, Instant now, int k) {
        var bounds = window.bounds(now);
        var lists = new ArrayList<List<Ranked>>();
        for (var shard : shards.all()) {
            var query = window == Window.ROLLING_HOUR ? rollingHour.top(bounds, k) : layout.top(window, bounds, k);
            lists.add(query.ranked(shard.db()));
        }
        return Ranked.merge(lists, k);
    }

    @Override
    public List<Explained> explain(Window window, Instant now, int k) {
        var bounds = window.bounds(now);
        var queries = window == Window.ROLLING_HOUR
                ? rollingHour.reads(bounds, k) : List.of(layout.top(window, bounds, k));
        var explained = new ArrayList<Explained>();
        for (var shard : shards.all()) {
            for (var query : queries) {
                explained.add(Explain.of(shard.index(), shard.db(), query));
            }
        }
        return explained;
    }
}
