package com.engineeringwithspringboot.newsaggregator.feed.read;

import com.engineeringwithspringboot.newsaggregator.feed.articles.ReadModel;
import com.engineeringwithspringboot.newsaggregator.feed.cache.FeedCache;
import java.time.Duration;

/**
 * ❌ Episode 3. Cache-aside with a TTL: on a miss, load the region's newest 1,000 articles from Postgres into Redis
 * for {@code feed.ttl} (30 minutes). Reads are fast while it lives. But an article published a minute after the
 * load stays invisible until the TTL runs out, and when it does, every reader of the region misses at once and
 * each one loads it again.
 */
class TtlCachePages extends CachedPages {

    private final ReadModel articles;
    private final int size;
    private final Duration ttl;

    TtlCachePages(FeedCache cache, ReadModel articles, FeedStats stats, int size, Duration ttl) {
        super(cache, articles, stats);
        this.articles = articles;
        this.size = size;
        this.ttl = ttl;
    }

    @Override
    protected FeedCache.Keys cached(String region) {
        var keys = cache.ttl(region);
        if (!cache.exists(keys)) {
            stats.databaseQuery();
            var newest = articles.firstPage(region, size + 1);
            boolean more = newest.size() > size;
            cache.load(keys, more ? newest.subList(0, size) : newest, more, ttl);
        }
        return keys;
    }
}
