package com.engineeringwithspringboot.newsaggregator.systemtests.ep07;

import org.junit.jupiter.api.Tag;

/**
 * ❌ Every new article waits for media-service to make its thumbnails: a held image host (or media-service down)
 * fails the poll, so the article waits with it, and the poll loop waits behind it.
 */
@Tag("known-broken")
class InlineThumbnailsTest extends ThumbnailContract {

    @Override
    protected String thumbnails() {
        return "inline";
    }
}
