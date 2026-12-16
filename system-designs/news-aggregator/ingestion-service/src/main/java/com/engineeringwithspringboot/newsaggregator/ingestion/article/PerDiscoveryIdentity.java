package com.engineeringwithspringboot.newsaggregator.ingestion.article;

import com.engineeringwithspringboot.newsaggregator.ingestion.rss.FeedItem;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 6. A "seen" set of links: an article is its link, exactly as it arrived, and a link already seen is
 * skipped. Publishers tag links per channel ({@code ?utm_source=rss} in the feed, {@code =websub} in a push), so
 * one story found both ways becomes two articles; and a correction arrives under a link already seen, so it is
 * dropped and the old headline stays.
 */
@Component
@ConditionalOnProperty(name = "ingestion.identity", havingValue = "per-discovery")
class PerDiscoveryIdentity implements Identity {

    @Override
    public String key(FeedItem item) {
        return item.link();
    }

    @Override
    public String url(FeedItem item) {
        return item.link();
    }

    @Override
    public boolean acceptsCorrections() {
        return false;
    }
}
