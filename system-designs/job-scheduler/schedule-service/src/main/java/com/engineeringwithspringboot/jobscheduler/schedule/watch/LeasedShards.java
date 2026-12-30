package com.engineeringwithspringboot.jobscheduler.schedule.watch;

import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Each shard has one watcher at a time, by a lease in DynamoDB. The watchers count each other and share the shards
 * evenly. One that dies simply stops renewing: its shards are free again after {@code schedule.lease}, and the
 * look-ahead is longer than the time between polls by more than that, so nothing is late.
 */
@Component
@ConditionalOnProperty(name = "schedule.watchers", havingValue = "leased-shards")
class LeasedShards implements Shards {

    private final String me = UUID.randomUUID().toString();
    private final ShardStore store;
    private final InstantSource clock;
    private final Duration lease;

    LeasedShards(ShardStore store, InstantSource clock, ScheduleProperties properties) {
        this.store = store;
        this.clock = clock;
        this.lease = properties.lease();
    }

    @Override
    public List<Shard> mine() {
        var now = clock.instant();
        store.alive(me, now.plus(lease));
        var state = store.read(now);
        long share = Math.ceilDiv(state.shards().size(), Math.max(1, state.watchersAlive()));
        var mine = new ArrayList<Shard>();
        for (var shard : state.shards()) {
            if (!me.equals(shard.owner()) || !shard.until().isAfter(now)) {
                continue;
            }
            if (mine.size() >= share) {
                store.release(shard.shard(), me);                         // somebody new has come: leave them some
            } else if (stillLong(shard.until(), now) || store.lease(shard.shard(), me, now, now.plus(lease))) {
                mine.add(new Shard(shard.shard(), shard.cursor(), shard.polledAt()));
            }
        }
        for (var shard : state.shards()) {
            if (mine.size() < share && !shard.until().isAfter(now)
                    && store.lease(shard.shard(), me, now, now.plus(lease))) {
                mine.add(new Shard(shard.shard(), shard.cursor(), shard.polledAt()));
            }
        }
        return mine;
    }

    /** More than half of the lease left: no need to write every few seconds. */
    private boolean stillLong(Instant until, Instant now) {
        return Duration.between(now, until).compareTo(lease.dividedBy(2)) > 0;
    }

    @Override
    public boolean keep(Shard shard) {
        var now = clock.instant();
        return store.lease(shard.number(), me, now, now.plus(lease));
    }

    @Override
    public void polled(Shard shard, Instant polledAt, Instant cursor) {
        store.polled(shard.number(), me, polledAt, cursor);
    }
}
