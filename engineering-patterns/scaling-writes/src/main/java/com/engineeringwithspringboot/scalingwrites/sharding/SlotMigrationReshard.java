package com.engineeringwithspringboot.scalingwrites.sharding;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Episode 7, the fix: move slots, not keys, and never route to a copy that is not complete.
 *
 * <ol>
 *   <li><b>Dual write.</b> Mark the moving slots: every create and like now goes to the old shard
 *       (still the source of truth for reads) and is copied to the new one.</li>
 *   <li><b>Backfill.</b> Copy what was there before dual writing began. Copies only ever raise a
 *       count, so the backfill and the live copies can land in any order.</li>
 *   <li><b>Verify.</b> Same rows, same totals, on both sides.</li>
 *   <li><b>Flip.</b> Slot by slot, under the slot's lock: the new shard becomes the owner.</li>
 *   <li><b>Clean up.</b> Delete the moved rows from the old shards.</li>
 * </ol>
 * Only the slots whose owner changes move: going from 4 to 8 shards, half of them.
 */
@Component("slot-migration")
public class SlotMigrationReshard implements ReshardStrategy {

    private final Topology topology;
    private final ShardedPosts posts;
    private final Shards shards;

    public SlotMigrationReshard(Topology topology, ShardedPosts posts, Shards shards) {
        this.topology = topology;
        this.posts = posts;
        this.shards = shards;
    }

    @Override
    public void reshard(int targetShards) {
        var moves = new HashMap<Integer, Integer>();             // slot -> new owner
        for (int slot = 0; slot < Slots.COUNT; slot++) {
            if (topology.ownerOf(slot) != slot % targetShards) moves.put(slot, slot % targetShards);
        }
        // Group by (old shard -> new shard): each group is copied and checked as a unit.
        Map<Move, List<Integer>> groups = moves.entrySet().stream().collect(Collectors.groupingBy(
                e -> new Move(topology.ownerOf(e.getKey()), e.getValue()),
                Collectors.mapping(Map.Entry::getKey, Collectors.toList())));

        topology.startMoving(moves);                                          // 1. dual write
        groups.forEach((move, slots) -> ModuloReshard.chunks(slots).forEach(chunk ->
                posts.inSlots(move.from(), chunk)
                        .forEach(post -> posts.upsertKeepingHigherCount(move.to(), post))));   // 2. backfill
        groups.forEach(this::awaitInSync);                                    // 3. verify
        moves.keySet().forEach(topology::finishMoving);                       // 4. flip
        topology.shards(targetShards);
        groups.forEach((move, slots) ->
                ModuloReshard.chunks(slots).forEach(chunk -> posts.deleteSlots(move.from(), chunk)));   // 5. clean up
    }

    private record Move(int from, int to) {
    }

    /** Rows and like totals match. A like in flight between its two writes can differ for a moment. */
    private void awaitInSync(Move move, List<Integer> slots) {
        for (int attempt = 0; attempt < 100; attempt++) {
            if (totals(move.from(), slots).equals(totals(move.to(), slots))) return;
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new IllegalStateException("Shard " + move.to() + " never caught up with shard " + move.from());
    }

    private List<Long> totals(int shard, List<Integer> slots) {
        return shards.jdbc(shard)
                .sql("SELECT count(*), coalesce(sum(like_count), 0) FROM posts WHERE slot = ANY(?)")
                .param(slots.toArray(Integer[]::new))
                .query((rs, _) -> List.of(rs.getLong(1), rs.getLong(2))).single();
    }
}
