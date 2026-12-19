package com.engineeringwithspringboot.newsfeed.feed.read;

import com.engineeringwithspringboot.newsfeed.feed.FeedProperties;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.Celebrities;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.OnOutage;
import com.engineeringwithspringboot.newsfeed.feed.PostRef;
import com.engineeringwithspringboot.newsfeed.feed.aws.Parallel;
import com.engineeringwithspringboot.newsfeed.feed.neighbours.Follows;
import com.engineeringwithspringboot.newsfeed.feed.neighbours.Posts;
import com.engineeringwithspringboot.newsfeed.feed.read.PrecomputedFeed.Fetched;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.util.List;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClientException;

/**
 * Episode 7's read half: the posts that were copied to nobody's feed, fetched from their authors. Which celebrities a
 * reader follows, and the top of each celebrity's posts, are kept for a few seconds: every follower's first page asks
 * for the same ones.
 *
 * <p>Episode 11: without follow-service nobody knows whose posts these are, and the rest of the feed is still there.
 */
class CelebrityPosts {

    private static final Logger log = LoggerFactory.getLogger(CelebrityPosts.class);
    private static final int TOP = 50;
    private static final int AT_ONCE = 16;

    private final Follows follows;
    private final Posts posts;
    private final boolean hybrid;
    private final boolean failWithThem;
    private final Cache<String, List<String>> followed;
    private final Cache<String, List<PostRef>> tops;

    CelebrityPosts(Follows follows, Posts posts, FeedProperties properties) {
        this.follows = follows;
        this.posts = posts;
        this.hybrid = properties.celebrities() == Celebrities.HYBRID;
        this.failWithThem = properties.onOutage() == OnOutage.FAIL;
        this.followed = Caffeine.newBuilder().expireAfterWrite(properties.celebrityListTtl()).maximumSize(100_000).build();
        this.tops = Caffeine.newBuilder().expireAfterWrite(properties.celebrityPostsTtl()).maximumSize(10_000).build();
    }

    Fetched of(String userId, String before, int size) {
        if (!hybrid) {
            return new Fetched(List.of(), false);
        }
        try {
            var authors = followed.get(userId, follows::celebritiesFollowedBy);
            var newest = FeedBuild.newest(size, Parallel.map(authors, AT_ONCE, a -> postsOf(a, before, size)).stream());
            return new Fetched(newest, false);
        } catch (RestClientException e) {
            if (failWithThem) {
                throw e;
            }
            log.warn("a feed without its celebrities: {}", e.toString());
            return new Fetched(List.of(), true);
        }
    }

    private List<PostRef> postsOf(String author, String before, int size) {
        return before != null || size > TOP ? posts.byAuthorForPage(author, before, size)
                : tops.get(author, a -> posts.byAuthorForPage(a, null, TOP)).stream().limit(size).toList();
    }
}
