package com.engineeringwithspringboot.postgres.posts;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class IlikeTest extends PostSearchContractTest {

    @Override
    protected String strategy() {
        return "ilike";
    }
}
