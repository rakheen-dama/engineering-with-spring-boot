package com.engineeringwithspringboot.showcase.instagram.feed.read;

import com.engineeringwithspringboot.showcase.instagram.feed.PostRef;
import com.engineeringwithspringboot.showcase.instagram.feed.feeds.Entries;
import com.engineeringwithspringboot.showcase.instagram.feed.feeds.Readers;
import com.engineeringwithspringboot.showcase.instagram.feed.neighbours.Follows;
import com.engineeringwithspringboot.showcase.instagram.feed.neighbours.Posts;
import java.util.List;
import org.springframework.stereotype.Component;

/** A feed from scratch: everybody the reader follows, and the newest posts of all of them together. */
@Component
class Everything {

    /** Posts put into a feed that is built. */
    private static final int A_FEED = 200;

    record Found(int accounts, List<PostRef> posts) {
    }

    private final Follows follows;
    private final Posts posts;
    private final Entries entries;
    private final Readers readers;

    Everything(Follows follows, Posts posts, Entries entries, Readers readers) {
        this.follows = follows;
        this.posts = posts;
        this.entries = entries;
        this.readers = readers;
    }

    Found of(String reader, String before, int limit) {
        var authors = follows.followedBy(reader);
        return new Found(authors.size(), authors.isEmpty() ? List.of() : posts.newestOf(authors, before, limit));
    }

    /**
     * Puts it into the reader's stored feed; how many posts. They are marked as here first: from then on every new post is copied, and one
     * made before is found here. If it fails half way, the mark stays and the next visit builds again.
     */
    int store(String reader) {
        readers.building(reader);
        var newest = of(reader, null, A_FEED).posts();
        if (newest.size() == A_FEED) {
            readers.raiseFloor(reader, newest.getLast().postId());
        }
        entries.add(reader, newest);
        readers.built(reader);
        return newest.size();
    }
}
