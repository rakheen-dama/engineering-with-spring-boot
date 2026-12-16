package com.engineeringwithspringboot.newsaggregator.feed.read;

import com.engineeringwithspringboot.newsaggregator.feed.article.ArticleView;
import com.engineeringwithspringboot.newsaggregator.feed.article.ReadModel;
import com.engineeringwithspringboot.newsaggregator.feed.cache.FeedCache;
import java.util.ArrayList;
import java.util.List;

/**
 * Pages from a cached feed, with the keyset cursor. When a page runs past the end of the cache and the cache was
 * trimmed (older articles exist), the rest of the page, and every page after it, comes from Postgres with the
 * same cursor, so there is no gap or repeat at the boundary. A page the cache can't give whole (an article listed
 * but not yet in the hash on the replica that answered) comes from Postgres too, rather than ending the feed early.
 */
abstract class CachedPages implements FeedReader {

    protected final FeedCache cache;
    private final ReadModel articles;
    protected final FeedStats stats;

    CachedPages(FeedCache cache, ReadModel articles, FeedStats stats) {
        this.cache = cache;
        this.articles = articles;
        this.stats = stats;
    }

    /** The region's cache, loaded first if this option loads on demand. */
    protected abstract FeedCache.Keys cached(String region);

    @Override
    public Page read(String region, int limit, String cursor) {
        // A cursor is checked (and written in its canonical form) before it reaches Redis: a malformed one is a 400
        // whatever the cache holds.
        var after = cursor == null ? null : Cursors.parse(cursor);
        cursor = after == null ? null : FeedCache.member(after.publishedAt(), after.id());
        var keys = cached(region);
        var cached = cache.page(keys, limit, cursor);
        if (!cached.complete()) {
            var rows = fromDatabase(region, limit, cursor);
            return new Page(rows, rows.size() < limit ? null : Cursors.after(rows.getLast()));
        }
        var page = new ArrayList<>(cached.articles());
        if (page.size() < limit && cache.trimmed(keys)) {
            var from = page.isEmpty() ? cursor : Cursors.after(page.getLast());
            page.addAll(fromDatabase(region, limit - page.size(), from));
        }
        return new Page(page, page.size() < limit ? null : Cursors.after(page.getLast()));
    }

    protected List<ArticleView> fromDatabase(String region, int limit, String cursor) {
        stats.databaseQuery();
        if (cursor == null) {
            return articles.firstPage(region, limit);
        }
        var after = Cursors.parse(cursor);
        return articles.pageAfter(region, limit, after.publishedAt(), after.id());
    }
}
