package com.engineeringwithspringboot.newsfeed.systemtests.ep07;

import org.junit.jupiter.api.Tag;

/** ❌ Everybody's posts are copied, however many followers they have. */
@Tag("known-broken")
class PushEverythingTest extends CelebrityContract {

    @Override
    String celebrities() {
        return "push";
    }
}
