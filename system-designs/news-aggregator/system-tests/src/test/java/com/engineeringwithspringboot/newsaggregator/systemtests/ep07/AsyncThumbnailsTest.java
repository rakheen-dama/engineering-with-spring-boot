package com.engineeringwithspringboot.newsaggregator.systemtests.ep07;

/** ✅ Articles go out at once; media-service makes thumbnails from news.articles and sends them on later. */
class AsyncThumbnailsTest extends ThumbnailContract {

    @Override
    protected String thumbnails() {
        return "async";
    }
}
