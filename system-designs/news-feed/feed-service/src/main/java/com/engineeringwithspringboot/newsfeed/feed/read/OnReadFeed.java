package com.engineeringwithspringboot.newsfeed.feed.read;

import com.engineeringwithspringboot.newsfeed.feed.neighbours.Follows;
import com.engineeringwithspringboot.newsfeed.feed.neighbours.Posts;
import java.util.stream.Stream;

/**
 * Fan-out on read: whom do they follow, and what did each of those post? Always right, and a query for every account
 * followed. As the way every page is made it is episode 3's ❌ option; it stays as the way to build a feed that isn't
 * stored, and to read on past the end of one that is.
 */
class OnReadFeed implements FeedBuild {

    private final Follows follows;
    private final Posts posts;

    OnReadFeed(Follows follows, Posts posts) {
        this.follows = follows;
        this.posts = posts;
    }

    @Override
    public Page page(String userId, String before, int size) {
        var followees = follows.followees(userId);
        return new Page(FeedBuild.newest(size, Stream.of(posts.byAuthors(followees, before, size))), false);
    }
}
