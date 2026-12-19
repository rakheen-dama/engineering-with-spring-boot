package com.engineeringwithspringboot.newsfeed.feed;

import java.net.URI;
import java.time.Duration;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("feed")
public record FeedProperties(Set<Role> roles, Cursor cursor, Build build, Layout layout, Jobs jobs,
                             Celebrities celebrities, OnFollow onFollow, FanoutTo fanoutTo, OnOutage onOutage,
                             int length, int chunkSize, Duration retention, Duration activeFor,
                             Duration celebrityListTtl, Duration celebrityPostsTtl,
                             Services services, Queues queues) {

    public enum Role { API, WORKER }

    /** Episode 2: what a page is continued from. */
    public enum Cursor { TIMESTAMP, POST_ID }

    /** Episode 3: when a feed is put together. */
    public enum Build { ON_READ, PRECOMPUTED }

    /** Episode 5: one item with a list of posts per reader, or an item per post. */
    public enum Layout { LIST, ENTRIES }

    /** Episode 6: a post's fan-out as one message, or in pieces. */
    public enum Jobs { WHOLE, CHUNKS }

    /** Episode 7: celebrities' posts copied like everybody's, or fetched on read. */
    public enum Celebrities { PUSH, HYBRID }

    /** Episode 8: what a new follow does to the follower's feed. */
    public enum OnFollow { NOTHING, BACKFILL }

    /** Episode 9: whose feeds are kept up to date. */
    public enum FanoutTo { EVERYONE, ACTIVE_ONLY }

    /** Episode 11: a feed without follow-service. */
    public enum OnOutage { FAIL, PARTIAL }

    /**
     * {@code optionalTimeout}: for the calls a page can do without; {@code postsTimeout}: for its posts;
     * {@code bulkTimeout}: for the workers, and for building a feed on read.
     */
    public record Services(URI posts, URI follows, Duration connectTimeout, Duration optionalTimeout,
                           Duration postsTimeout, Duration bulkTimeout) {
    }

    /** {@code attempts}: after that many, a message goes to the dead-letter queue. */
    public record Queues(String fanout, String chunks, String follows, String deadLetters, Duration visibility,
                         Duration followDelay, int attempts, int threads, Duration longPoll) {
    }
}
