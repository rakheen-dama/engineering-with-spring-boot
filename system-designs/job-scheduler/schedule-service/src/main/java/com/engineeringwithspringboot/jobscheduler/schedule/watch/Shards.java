package com.engineeringwithspringboot.jobscheduler.schedule.watch;

import java.time.Instant;
import java.util.List;

/** Episode 7b: which part of the runs this watcher looks after. */
interface Shards {

    /** {@code cursor}: no run due before it is still waiting to be handed over; {@code polledAt}: the last whole poll. */
    record Shard(int number, Instant cursor, Instant polledAt) {
    }

    /** Called with every tick: the shards this watcher is to poll. */
    List<Shard> mine();

    /** Right before a poll: false if the shard is no longer this watcher's. */
    boolean keep(Shard shard);

    void polled(Shard shard, Instant polledAt, Instant cursor);
}
