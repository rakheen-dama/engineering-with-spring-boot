package com.engineeringwithspringboot.scalingwrites.sharding;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.springframework.stereotype.Component;

/**
 * Episode 7, broken: change {@code % 4} to {@code % 8}, then move the data.
 *
 * <p>Half the slots get a new home the moment the routing changes, but their posts are still
 * on the old shard until the copy reaches them. In that window, reads of those posts find
 * nothing and likes on them fail. Doing the copy first does not help either: then the copy is
 * stale by the time routing flips.
 */
@Component("modulo")
public class ModuloReshard implements ReshardStrategy {

    private final Topology topology;
    private final ShardedPosts posts;

    public ModuloReshard(Topology topology, ShardedPosts posts) {
        this.topology = topology;
        this.posts = posts;
    }

    @Override
    public void reshard(int targetShards) {
        int oldShards = topology.shards();

        // 1. Route every slot by the new modulo, right away.
        for (int slot = 0; slot < Slots.COUNT; slot++) topology.reassign(slot, slot % targetShards);
        topology.shards(targetShards);

        // 2. Then move each slot's posts to their new home.
        for (int from = 0; from < oldShards; from++) {
            int source = from;
            List<Integer> leaving = IntStream.range(0, Slots.COUNT)
                    .filter(slot -> slot % oldShards == source && slot % targetShards != source)
                    .boxed().toList();
            for (var chunk : chunks(leaving)) {
                for (var post : posts.inSlots(source, chunk)) posts.insert(post.slot() % targetShards, post);
                posts.deleteSlots(source, chunk);
            }
        }
    }

    static List<List<Integer>> chunks(List<Integer> slots) {
        var chunks = new ArrayList<List<Integer>>();
        for (int i = 0; i < slots.size(); i += 256) chunks.add(slots.subList(i, Math.min(slots.size(), i + 256)));
        return chunks;
    }
}
