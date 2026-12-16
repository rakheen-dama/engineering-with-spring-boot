package com.engineeringwithspringboot.newsaggregator.systemtests.ep07b;

/**
 * ✅ Object storage behind the edge, at a key named after the image's bytes: cached for a year, and a new image is a
 * new URL.
 */
class ContentHashTest extends ThumbnailStoreContract {

    @Override
    protected String store() {
        return "content-hash";
    }
}
