package com.engineeringwithspringboot.redis.feed;

class StreamFeedTest extends FeedContractTest {

    @Override
    protected String strategy() {
        return "stream";
    }
}
