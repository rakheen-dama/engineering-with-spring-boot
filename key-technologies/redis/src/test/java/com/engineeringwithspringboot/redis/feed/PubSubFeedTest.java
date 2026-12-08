package com.engineeringwithspringboot.redis.feed;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class PubSubFeedTest extends FeedContractTest {

    @Override
    protected String strategy() {
        return "pubsub";
    }
}
