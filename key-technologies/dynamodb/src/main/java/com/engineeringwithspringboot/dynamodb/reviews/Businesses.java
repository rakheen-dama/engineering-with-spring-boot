package com.engineeringwithspringboot.dynamodb.reviews;

import com.engineeringwithspringboot.dynamodb.support.Read;
import java.util.List;
import java.util.Optional;

/** Episode 4: a Yelp-style business page. The header (name, city) is read far more often than the reviews. */
public interface Businesses {

    record Business(String id, String name, String city) {
    }

    record Review(String reviewId, String author, int stars, String text) {
    }

    void create(Business business);

    /** Returns the write units DynamoDB charged for adding the review. */
    double addReview(String businessId, String author, int stars, String text);

    Read<Optional<Business>> header(String businessId);

    /** Newest first. */
    Read<List<Review>> reviews(String businessId, int limit);
}
