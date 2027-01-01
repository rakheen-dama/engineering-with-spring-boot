package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

/**
 * The shards' lists as one: most loans first, equal counts by the bytes of the title id, which is the order in which each shard
 * has cut its own (gap 17). It is exact because all of a title's loans are on one shard.
 *
 * @param firstTen how many of the first ten each shard gave, in order of the shards
 */
record Merged(List<Title> titles, List<Integer> firstTen) {

    private static final Comparator<Title> ORDER = Comparator.comparingLong(Title::loans).reversed()
            .thenComparing(title -> title.titleId().getBytes(StandardCharsets.UTF_8), Arrays::compareUnsigned);

    private record Place(Title title, int shard) {
    }

    static Merged of(Collection<List<Title>> lists, int keep) {
        var places = new ArrayList<Place>();
        int shard = 0;
        for (var list : lists) {
            for (var title : list) {
                places.add(new Place(title, shard));
            }
            shard++;
        }
        places.sort(Comparator.comparing(Place::title, ORDER));
        var kept = places.subList(0, Math.min(keep, places.size()));
        var ten = kept.subList(0, Math.min(10, kept.size()));
        return new Merged(kept.stream().map(Place::title).toList(), IntStream.range(0, lists.size())
                .mapToObj(one -> (int) ten.stream().filter(place -> place.shard() == one).count()).toList());
    }
}
