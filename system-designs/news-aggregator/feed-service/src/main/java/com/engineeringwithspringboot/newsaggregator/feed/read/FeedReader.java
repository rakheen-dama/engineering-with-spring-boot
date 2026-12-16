package com.engineeringwithspringboot.newsaggregator.feed.read;

/**
 * Serves one page of a region's feed. {@code cursor} is what the previous page returned as {@code next} (null for
 * the first page). Episode 2 decides what a cursor is; episode 3 where pages come from.
 */
public interface FeedReader {

    Page read(String region, int limit, String cursor);
}
