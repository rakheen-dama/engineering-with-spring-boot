package com.engineeringwithspringboot.jobscheduler.schedule.watch;

import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunKeys;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** ❌ More watchers, so that one can fail: each of them polls everything, and sends everything. */
@Component
@ConditionalOnProperty(name = "schedule.watchers", havingValue = "all-read-all")
class AllShards implements Shards {

    private final Map<Integer, Shard> shards = new ConcurrentHashMap<>();

    AllShards(RunKeys keys, InstantSource clock, ScheduleProperties properties) {
        var cursor = clock.instant().minus(properties.slack());
        IntStream.range(0, keys.shards()).forEach(i -> shards.put(i, new Shard(i, cursor, Instant.EPOCH)));
    }

    @Override
    public List<Shard> mine() {
        return List.copyOf(shards.values());
    }

    @Override
    public boolean keep(Shard shard) {
        return true;
    }

    @Override
    public void polled(Shard shard, Instant polledAt, Instant cursor) {
        shards.put(shard.number(), new Shard(shard.number(), cursor, polledAt));
    }
}
