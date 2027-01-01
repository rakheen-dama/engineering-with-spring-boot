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

    /** The partitions that are counted there and have no mark yet. */
    List<Integer> unmarked(Shard shard) {
        var marked = positions.stream().filter(position -> position.countedUpTo() != null).map(Position::partition).toList();
        return shard.partitions().stream().filter(partition -> !marked.contains(partition)).toList();
    }

    /** The oldest mark of all: what holds for figures of all shards together. Only if none is {@link #unmarked}. */
    static Instant countedUpTo(Collection<Progress> shards) {
        return shards.stream().flatMap(shard -> shard.positions().stream()).map(Position::countedUpTo).min(Instant::compareTo)
                .orElseThrow();
    }

    static List<Missing> missing(Collection<Progress> shards) {
        return shards.stream().flatMap(shard -> shard.missing().stream()).toList();
    }
}
