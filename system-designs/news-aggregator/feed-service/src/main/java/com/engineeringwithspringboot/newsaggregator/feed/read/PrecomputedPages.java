package com.engineeringwithspringboot.newsaggregator.feed.read;

import com.engineeringwithspringboot.newsaggregator.feed.articles.ReadModel;
import com.engineeringwithspringboot.newsaggregator.feed.cache.FeedCache;

/**
 * ✅ Episode 3. Each region's feed is kept in Redis by the consumer of {@code news.articles}: a new or changed
 * article is written there as soon as it arrives (the newest 1,000 per region). Reads never wait for a load,
 * nothing expires, and the feed is as fresh as the consumer. Only pages deeper than the cache go to Postgres.
 */
class PrecomputedPages extends CachedPages {

    PrecomputedPages(FeedCache cache, ReadModel articles, FeedStats stats) {
        super(cache, articles, stats);
    }

    @Override
    protected FeedCache.Keys cached(String region) {
        return cache.precomputed(region);
    }
}
