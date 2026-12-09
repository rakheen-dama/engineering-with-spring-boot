package com.engineeringwithspringboot.postgres.posts;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class JsonbArrowTest extends TaggedVideosContractTest {

    @Override
    protected String strategy() {
        return "jsonb-arrow";
    }
}
