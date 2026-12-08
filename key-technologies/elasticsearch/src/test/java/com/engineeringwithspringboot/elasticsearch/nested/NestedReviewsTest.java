package com.engineeringwithspringboot.elasticsearch.nested;

class NestedReviewsTest extends ReviewSearchContractTest {

    @Override
    protected String strategy() {
        return "nested";
    }
}
