package com.engineeringwithspringboot.newsaggregator.systemtests.ep07b;

import org.junit.jupiter.api.Tag;

/**
 * ❌ Object storage behind the edge, at a key named after the article: a replaced image overwrites the old one at
 * the same URL, and the edge keeps serving the old one until its copy expires.
 */
@Tag("known-broken")
class ByArticleKeyTest extends ThumbnailStoreContract {

    @Override
    protected String store() {
        return "by-article-key";
    }
}
