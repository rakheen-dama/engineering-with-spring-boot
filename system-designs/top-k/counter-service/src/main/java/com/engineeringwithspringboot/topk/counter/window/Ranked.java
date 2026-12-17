package com.engineeringwithspringboot.topk.counter.window;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

/** One video and its count. A top K is sorted by views, most first; ties by video id, so every answer is unique. */
public record Ranked(String videoId, long views) {

    public static final Comparator<Ranked> ORDER =
            Comparator.comparingLong(Ranked::views).reversed().thenComparing(Ranked::videoId);

    /**
     * Merges the shards' top K lists: sums each video's counts, then takes the K largest. Exact only when every video
     * is counted on one shard (episode 7): a video that is K+1st on every shard is in no list, whatever its total.
     */
    public static List<Ranked> merge(List<List<Ranked>> shards, int k) {
        var totals = new HashMap<String, Long>();
        for (var shard : shards) {
            for (var r : shard) {
                totals.merge(r.videoId(), r.views(), Long::sum);
            }
        }
        return totals.entrySet().stream().map(e -> new Ranked(e.getKey(), e.getValue()))
                .sorted(ORDER).limit(k).toList();
    }
}
