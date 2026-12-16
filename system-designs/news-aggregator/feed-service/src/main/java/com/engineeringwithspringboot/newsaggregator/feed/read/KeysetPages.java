package com.engineeringwithspringboot.newsaggregator.feed.read;

import com.engineeringwithspringboot.newsaggregator.feed.articles.ArticleView;
import com.engineeringwithspringboot.newsaggregator.feed.articles.ReadModel;
import java.util.List;

/**
 * ✅ Episode 2. The cursor is the last article's (published_at, id); the next page is everything after it in that
 * order: {@code WHERE (published_at, id) < (:at, :id)}. Ties in time are ordered by id, so every article is shown
 * exactly once, and new articles above the cursor don't move it. One index range scan, whatever the depth.
 */
class KeysetPages implements FeedReader {

    private final ReadModel articles;
    private final FeedStats stats;

    KeysetPages(ReadModel articles, FeedStats stats) {
        this.articles = articles;
        this.stats = stats;
    }

    @Override
    public Page read(String region, int limit, String cursor) {
        stats.databaseQuery();
        List<ArticleView> rows;
        if (cursor == null) {
            rows = articles.firstPage(region, limit);
        } else {
            var after = Cursors.parse(cursor);
            rows = articles.pageAfter(region, limit, after.publishedAt(), after.id());
        }
        return new Page(rows, rows.size() < limit ? null : Cursors.after(rows.getLast()));
    }
}
