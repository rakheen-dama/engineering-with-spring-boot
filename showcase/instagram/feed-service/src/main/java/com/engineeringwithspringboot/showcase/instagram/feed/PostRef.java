package com.engineeringwithspringboot.showcase.instagram.feed;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/** A post as a feed knows it. Ids are UUIDv7: they sort by time. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PostRef(String postId, String authorId) {

    /** The newest {@code limit} of several lists together, newest first. A post that is in two of them counts once. */
    public static List<PostRef> newest(int limit, Stream<? extends Collection<PostRef>> lists) {
        return lists.flatMap(Collection::stream).distinct().sorted(Comparator.comparing(PostRef::postId).reversed()).limit(limit).toList();
    }
}
