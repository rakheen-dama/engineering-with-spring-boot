package com.engineeringwithspringboot.newsaggregator.feed.read;

import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/** What feed reads cost: how many went to Postgres. Episode 3's contract reads it ({@code GET /internal/stats}). */
@Component
public class FeedStats {

    private final AtomicLong databaseQueries = new AtomicLong();

    public void databaseQuery() {
        databaseQueries.incrementAndGet();
    }

    public long databaseQueries() {
        return databaseQueries.get();
    }
}
