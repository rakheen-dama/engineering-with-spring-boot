package com.engineeringwithspringboot.newsaggregator.ingestion.rss;

import java.util.List;

/** A parsed feed: its items, and the WebSub hub and self URL it advertises (null when it has no hub). */
public record Feed(List<FeedItem> items, String hubUrl, String selfUrl) {
}
