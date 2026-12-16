package com.engineeringwithspringboot.newsaggregator.feed.cache;

import com.engineeringwithspringboot.newsaggregator.feed.FeedProperties;
import com.engineeringwithspringboot.newsaggregator.feed.articles.ReadModel;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * Rebuilds a precomputed feed that is missing at startup (Redis restarted empty, or the cache was flushed) from the
 * read model, newest first. It runs before the Kafka listeners start (they start with the application context's
 * lifecycle, after every singleton is ready), so no consumer write can make a region's key exist first and hide
 * that the rest of its feed is missing. A Redis that loses its data while this service runs is not rebuilt (README,
 * "Known limits").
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
            if (!cache.exists(keys)) {
                for (var article : articles.firstPage(region, properties.cacheSize() + 1)) {
                    cache.upsert(keys, article);
                }
            }
        }
    }
}
