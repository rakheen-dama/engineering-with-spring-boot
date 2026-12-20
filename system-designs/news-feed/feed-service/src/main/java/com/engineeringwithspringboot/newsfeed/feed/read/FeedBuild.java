package com.engineeringwithspringboot.newsfeed.feed.read;

import com.engineeringwithspringboot.newsfeed.feed.PostRef;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/** Episode 3: where a page of somebody's feed comes from. */
public interface FeedBuild {

    /** {@code partial}: something that belongs in it could not be fetched (episode 11). */
    record Page(List<PostRef> posts, boolean partial) {
    }

    /** Up to {@code size} posts older than the post id {@code before} (null: the newest), newest first. */
    Page page(String userId, String before, int size);

    /** The newest {@code size} of several lists together. A post that is in two of them counts once. */
    static List<PostRef> newest(int size, Stream<? extends Collection<PostRef>> lists) {
        return lists.flatMap(Collection::stream).distinct()
                .sorted(Comparator.comparing(PostRef::postId).reversed()).limit(size).toList();
    }
}
