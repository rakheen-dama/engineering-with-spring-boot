package com.engineeringwithspringboot.newsaggregator.feed.cache;

import com.engineeringwithspringboot.newsaggregator.feed.FeedProperties;
import com.engineeringwithspringboot.newsaggregator.feed.articles.ArticleView;
import org.springframework.stereotype.Component;

/**
 * Keeps the precomputed feeds current (episode 3): every change the read model applied is written to the article's
 * regional feed at once. With the other cache options there is nothing to keep current.
 */
@Component
public class CacheWriter {

    private final FeedCache cache;
    private final boolean precomputed;

    CacheWriter(FeedCache cache, FeedProperties properties) {
        this.cache = cache;
        this.precomputed = properties.cache() == FeedProperties.Cache.PRECOMPUTED;
    }

    public void changed(ArticleView article) {
        if (precomputed) {
            cache.upsert(cache.precomputed(article.region()), article);
        }
    }
}
