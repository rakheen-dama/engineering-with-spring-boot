package com.engineeringwithspringboot.newsaggregator.feed.read;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ✅ Episode 8 ({@code feed.redis.reads=near-cache}): replica reads, and each instance keeps every page it served for
 * {@code feed.near-cache} (1 s). In a spike every reader of a region asks for the same few pages, so Redis sees about
 * one read per page per instance per second, however many readers there are; readers that miss together wait for
 * one read. The price: a page may be one second older than the replica's.
 */
class NearCachePages implements FeedReader {

    /** Pages kept at most (old ones are dropped first when it is exceeded): a few regions' first pages. */
    private static final int MAX_PAGES = 10_000;

    private record Key(String region, int limit, String cursor) {
    }

    private record Entry(CompletableFuture<Page> page, long loadedAt) {
    }

    private final FeedReader redis;
    private final long ttlNanos;
    private final ConcurrentHashMap<Key, Entry> pages = new ConcurrentHashMap<>();

    NearCachePages(FeedReader redis, Duration ttl) {
        this.redis = redis;
        this.ttlNanos = ttl.toNanos();
    }

    @Override
    public Page read(String region, int limit, String cursor) {
        var key = new Key(region, limit, cursor);
        long now = System.nanoTime();
        var mine = new Entry(new CompletableFuture<>(), now);
        var entry = pages.compute(key, (k, kept) -> kept != null && now - kept.loadedAt() < ttlNanos ? kept : mine);
        if (entry == mine) {
            try {
                mine.page().complete(redis.read(region, limit, cursor));
            } catch (RuntimeException e) {
                pages.remove(key, mine);        // a failure isn't kept: the next reader tries again
                mine.page().completeExceptionally(e);
            }
            if (pages.size() > MAX_PAGES) {
                pages.values().removeIf(e -> now - e.loadedAt() >= ttlNanos);
            }
        }
        try {
            return entry.page().join();
        } catch (CompletionException e) {
            throw e.getCause() instanceof RuntimeException cause ? cause : e;
        }
    }
}
