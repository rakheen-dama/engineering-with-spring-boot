package com.engineeringwithspringboot.dynamodb.reviews;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.engineeringwithspringboot.dynamodb.DynamoDbIntegrationTest;
import com.engineeringwithspringboot.dynamodb.reviews.Businesses.Business;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;

/**
 * Episode 4: a business's cost to read and to review must not grow with its reviews, and it must be able to
 * collect as many as people write. Every number is DynamoDB's ConsumedCapacity.
 */
@DynamoDbIntegrationTest
public abstract class BusinessesContractTest {

    /** About 2 KB: a long-ish review. A review item costs 3 write units (2 KB of text plus its other attributes). */
    static final String REVIEW = "Great tacos, slow service. ".repeat(75);

    @Autowired Map<String, Businesses> strategies;

    protected abstract String strategy();

    Businesses businesses() {
        return strategies.get(strategy());
    }

    String newBusiness(int reviews) {
        var id = "biz-" + UUID.randomUUID();
        businesses().create(new Business(id, "Taqueria Sol", "Cape Town"));
        for (int i = 0; i < reviews; i++) businesses().addReview(id, "reviewer-" + i, 1 + i % 5, REVIEW);
        return id;
    }

    @Test
    void readingTheHeaderCostsOneSmallItemWhateverTheReviewCount() {
        var id = newBusiness(50);

        var header = businesses().header(id);

        assertThat(header.value()).contains(new Business(id, "Taqueria Sol", "Cape Town"));
        assertThat(header.capacity())
                .as("read units to show the name and city of a business with 50 reviews")
                .isLessThanOrEqualTo(0.5);
    }

    @Test
    void addingAReviewCostsTheReviewNotTheBusiness() {
        var id = newBusiness(49);

        double fiftieth = businesses().addReview(id, "reviewer-50", 5, REVIEW);

        assertThat(fiftieth).as("write units charged for the 50th ~2 KB review").isLessThanOrEqualTo(3.0);
    }

    @Test
    void aBusinessCanCollectTwoHundredFiftyReviews() {
        var id = newBusiness(0);
        for (int i = 1; i <= 250; i++) {
            try {
                businesses().addReview(id, "reviewer-" + i, 4, REVIEW);
            } catch (DynamoDbException refused) {
                fail("review %d of 250 refused by DynamoDB: %s", i, refused.awsErrorDetails().errorMessage());
            }
        }

        assertThat(businesses().reviews(id, 300).returned()).isEqualTo(250);
    }
}
