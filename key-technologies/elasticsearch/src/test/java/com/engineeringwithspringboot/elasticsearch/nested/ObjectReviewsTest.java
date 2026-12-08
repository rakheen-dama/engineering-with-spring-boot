package com.engineeringwithspringboot.elasticsearch.nested;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class ObjectReviewsTest extends ReviewSearchContractTest {

    @Override
    protected String strategy() {
        return "object";
    }
}
