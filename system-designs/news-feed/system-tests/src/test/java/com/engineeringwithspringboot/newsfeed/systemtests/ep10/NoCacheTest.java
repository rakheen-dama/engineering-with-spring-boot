package com.engineeringwithspringboot.newsfeed.systemtests.ep10;

import org.junit.jupiter.api.Tag;

/** ❌ Every read of the post goes to its one item in DynamoDB. */
@Tag("known-broken")
class NoCacheTest extends ViralPostContract {

    @Override
    String cache() {
        return "none";
    }
}
