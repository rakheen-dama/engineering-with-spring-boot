package com.engineeringwithspringboot.newsaggregator.feed.read;

import com.engineeringwithspringboot.newsaggregator.feed.articles.ArticleView;
import java.util.List;

/** One page of a feed, and what to send for the next one (null at the end). */
public record Page(List<ArticleView> articles, String next) {
}
