package com.engineeringwithspringboot.newsaggregator.feed.read;

import com.engineeringwithspringboot.newsaggregator.feed.FeedProperties;
import com.engineeringwithspringboot.newsaggregator.feed.FeedProperties.Pagination;
import com.engineeringwithspringboot.newsaggregator.feed.articles.ReadModel;
import com.engineeringwithspringboot.newsaggregator.feed.cache.FeedCache;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Chooses the reader from {@code feed.cache} (episode 3) and, without a cache, {@code feed.pagination} (episode 2);
 * with {@code feed.redis.reads=near-cache} (episode 8) each instance keeps the pages it served for a moment.
 */
@Configuration
class FeedReaders {

    @Bean
    FeedReader feedReader(FeedProperties properties, ReadModel articles, FeedCache cache, FeedStats stats) {
        if (properties.cache() != FeedProperties.Cache.NONE && properties.pagination() != Pagination.KEYSET) {
            throw new IllegalStateException("feed.cache=" + properties.cache() + " pages with the keyset cursor: "
                    + "set feed.pagination=keyset");
        }
        var reader = switch (properties.cache()) {
            case NONE -> switch (properties.pagination()) {
                case OFFSET -> new OffsetPages(articles, stats);
                case TIMESTAMP -> new TimestampPages(articles, stats);
                case KEYSET -> new KeysetPages(articles, stats);
            };
            case TTL -> new TtlCachePages(cache, articles, stats, properties.cacheSize(), properties.ttl());
            case PRECOMPUTED -> new PrecomputedPages(cache, articles, stats);
        };
        return properties.redis().reads() == FeedProperties.Reads.NEAR_CACHE
                ? new NearCachePages(reader, properties.nearCache()) : reader;
    }
}
