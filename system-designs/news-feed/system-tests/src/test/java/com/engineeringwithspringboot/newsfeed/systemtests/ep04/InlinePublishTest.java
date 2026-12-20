package com.engineeringwithspringboot.newsfeed.systemtests.ep04;

import org.junit.jupiter.api.Tag;

/** ❌ feed-service writes every follower's feed before the author gets an answer. */
@Tag("known-broken")
class InlinePublishTest extends PostingContract {

    @Override
    String publish() {
        return "inline";
    }
}
