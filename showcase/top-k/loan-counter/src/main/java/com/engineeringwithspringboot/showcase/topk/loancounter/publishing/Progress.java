package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Missing;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Position;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard;
import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** How far a shard has counted and what it knows to be missing: true for whatever else was read in the same {@link Shard#write}. */
record Progress(List<Position> positions, List<Missing> missing) {

    static Progress of(Shard shard) {
        return new Progress(Position.all(shard.db()), Missing.all(shard.db()));
    }

    /** Whether every partition that is counted there has a mark. */
    boolean isMarked(Shard shard) {
        return positions.stream().filter(position -> position.countedUpTo() != null).map(Position::partition).toList()
                .containsAll(shard.partitions());
    }

    /** The oldest mark of all: what holds for figures of all shards together. Only if each {@link #isMarked}. */
    static Instant countedUpTo(Collection<Progress> shards) {
        return shards.stream().flatMap(shard -> shard.positions().stream()).map(Position::countedUpTo).min(Instant::compareTo)
                .orElseThrow();
    }

    static List<Missing> missing(Collection<Progress> shards) {
        return shards.stream().flatMap(shard -> shard.missing().stream()).toList();
    }
}
