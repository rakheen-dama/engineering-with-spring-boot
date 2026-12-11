package com.engineeringwithspringboot.dynamodb.reviews;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class EmbeddedReviewsTest extends BusinessesContractTest {

    @Override
    protected String strategy() {
        return "embedded-reviews";
    }
}
