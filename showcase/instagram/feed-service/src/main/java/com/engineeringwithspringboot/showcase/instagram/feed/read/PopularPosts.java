package com.engineeringwithspringboot.showcase.instagram.feed.read;

import com.engineeringwithspringboot.showcase.instagram.feed.PostRef;
import com.engineeringwithspringboot.showcase.instagram.feed.neighbours.Follows;
import com.engineeringwithspringboot.showcase.instagram.feed.neighbours.Posts;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Kept;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Parallel;
import java.time.Duration;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * What popular accounts post is copied to nobody's feed: it is fetched from them on reading. Whom of them a reader follows, and each one's
 * newest posts, are kept for some seconds: every follower's first page asks for the same.
 */
@Component
class PopularPosts {

    private static final int NEWEST = 50;
    private static final int AT_ONCE = 16;

    /** @param accounts how many were asked */
    record Found(int accounts, List<PostRef> posts) {
    }

    /** A follow or an unfollow makes another revision, and so another question. */
    private record Asking(String reader, long revision) {
    }

    private final Follows follows;
    private final Posts posts;
    private final Kept<Asking, List<String>> followed = new Kept<>(Duration.ofSeconds(5), 20_000);
    private final Kept<String, List<PostRef>> newest = new Kept<>(Duration.ofSeconds(3), 2_000);

    PopularPosts(Follows follows, Posts posts) {
        this.follows = follows;
        this.posts = posts;
    }

    /** The newest of theirs that are older than {@code before} (null: the newest of all). */
    Found of(String reader, long revision, String before, int limit) {
        var authors = followed.get(new Asking(reader, revision), () -> follows.popularFollowedBy(reader));
        if (authors.isEmpty()) {
            return new Found(0, List.of());
        }
        var theirs = posts.forPopular(() -> Parallel.map(authors, AT_ONCE, author -> before == null
                ? newest.get(author, () -> posts.ofPopular(author, null, NEWEST)) : posts.ofPopular(author, before, limit)));
        return new Found(authors.size(), PostRef.newest(limit, theirs.stream()));
    }
}
