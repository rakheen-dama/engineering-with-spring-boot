package com.engineeringwithspringboot.dynamodb.reviews;

import com.engineeringwithspringboot.dynamodb.reviews.Businesses.Business;
import com.engineeringwithspringboot.dynamodb.reviews.Businesses.Review;
import java.util.Map;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

final class ReviewItems {

    static Map<String, AttributeValue> business(Business b) {
        return Map.of("business_id", s(b.id()), "name", s(b.name()), "city", s(b.city()));
    }

    static Business business(Map<String, AttributeValue> item) {
        return new Business(item.get("business_id").s(), item.get("name").s(), item.get("city").s());
    }

    /** A review as a map: an embedded list element, or (with the business id) an item of its own. */
    static Map<String, AttributeValue> review(Review r) {
        return Map.of("review_id", s(r.reviewId()), "author", s(r.author()),
                "stars", AttributeValue.fromN(Integer.toString(r.stars())), "text", s(r.text()));
    }

    static Review review(Map<String, AttributeValue> item) {
        return new Review(item.get("review_id").s(), item.get("author").s(),
                Integer.parseInt(item.get("stars").n()), item.get("text").s());
    }

    static AttributeValue s(String value) {
        return AttributeValue.fromS(value);
    }

    private ReviewItems() {
    }
}
