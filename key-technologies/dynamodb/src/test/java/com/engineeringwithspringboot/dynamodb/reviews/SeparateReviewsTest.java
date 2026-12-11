package com.engineeringwithspringboot.dynamodb.reviews;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SeparateReviewsTest extends BusinessesContractTest {

    @Override
    protected String strategy() {
        return "separate-reviews";
    }

    /** One Query response stops at 1 MB read: 600 reviews of ~2 KB need a second page. */
    @Test
    void aPageLargerThanOneResponseIsComplete() {
        var id = newBusiness(600);

        var reviews = businesses().reviews(id, 1_000);

        assertThat(reviews.returned()).isEqualTo(600);
    }
}
