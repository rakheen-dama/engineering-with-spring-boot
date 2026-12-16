package com.engineeringwithspringboot.newsaggregator.feed.cache;

import com.engineeringwithspringboot.newsaggregator.feed.FeedProperties;
import com.engineeringwithspringboot.newsaggregator.feed.article.ReadModel;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * Writes every region's newest articles from the read model into its precomputed feed at startup, newest first: a
 * feed that is missing (Redis restarted empty, the cache flushed) or partial (an earlier rebuild was interrupted) is
 * whole again, and a complete one is untouched (the cache keeps the newer {@code rev}, so rewriting is harmless). It
 * runs before the Kafka listeners start (they start with the application context's lifecycle, after every singleton
 * is ready). A Redis that loses its data while this service runs is not rebuilt (README, "Known limits").
 */
@Component
class CacheWarmer implements SmartInitializingSingleton {

    private final FeedProperties properties;
    private final ReadModel articles;
    private final FeedCache cache;

    CacheWarmer(FeedProperties properties, ReadModel articles, FeedCache cache) {
        this.properties = properties;
        this.articles = articles;
        this.cache = cache;
    }

    @Override
    public void afterSingletonsInstantiated() {
        if (properties.cache() != FeedProperties.Cache.PRECOMPUTED) {
            return;
        }
        for (var region : articles.regions()) {
            var keys = cache.precomputed(region);
            for (var article : articles.firstPage(region, properties.cacheSize() + 1)) {
                cache.upsert(keys, article);
            }
        }
    }
}
