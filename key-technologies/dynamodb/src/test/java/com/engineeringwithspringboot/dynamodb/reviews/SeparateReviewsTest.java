package com.engineeringwithspringboot.dynamodb.reviews;

class SeparateReviewsTest extends BusinessesContractTest {

    @Override
    protected String strategy() {
        return "separate-reviews";
    }
}
