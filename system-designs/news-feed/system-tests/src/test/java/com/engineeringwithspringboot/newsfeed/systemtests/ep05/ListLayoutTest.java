package com.engineeringwithspringboot.newsfeed.systemtests.ep05;

import org.junit.jupiter.api.Tag;

/** ❌ One item per reader, the new post put in front of its list. */
@Tag("known-broken")
class ListLayoutTest extends FeedEntryContract {

    @Override
    String layout() {
        return "list";
    }
}
