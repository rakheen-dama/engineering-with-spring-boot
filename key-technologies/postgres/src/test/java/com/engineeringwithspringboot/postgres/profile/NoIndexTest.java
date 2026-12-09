package com.engineeringwithspringboot.postgres.profile;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class NoIndexTest extends LatestPostsContractTest {

    @Override
    protected String strategy() {
        return "no-index";
    }
}
