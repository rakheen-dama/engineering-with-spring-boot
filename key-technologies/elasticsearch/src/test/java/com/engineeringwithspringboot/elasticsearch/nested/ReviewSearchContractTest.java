package com.engineeringwithspringboot.elasticsearch.nested;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.elasticsearch.ElasticsearchIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;

@ElasticsearchIntegrationTest
public abstract class ReviewSearchContractTest {

    @Autowired Map<String, ReviewSearch> strategies;

    protected abstract String strategy();

    ReviewSearch search() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void books() throws Exception {
        search().createIndex();
        search().addAll(List.of(
                new ReviewedBook("gatsby", "The Great Gatsby", List.of(
                        new Review("reader1", 2, "Not for me"),
                        new Review("reader2", 5, "A masterpiece"))),
                new ReviewedBook("mockingbird", "To Kill a Mockingbird", List.of(
                        new Review("reader1", 5, "Powerful and moving")))));
    }

    @Test
    void bothConditionsMustHoldForTheSameReview() throws Exception {
        assertThat(search().ratedAtLeast("reader1", 4))
                .as("reader1 gave Gatsby 2 stars; reader2's 5 stars must not count for reader1")
                .containsExactly("mockingbird");
    }

    @Test
    void aSingleMatchingReviewIsFound() throws Exception {
        assertThat(search().ratedAtLeast("reader2", 5)).containsExactly("gatsby");
    }
}
