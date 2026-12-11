package com.engineeringwithspringboot.dynamodb.reviews;

import static com.engineeringwithspringboot.dynamodb.support.Keys.compositeTable;
import static com.engineeringwithspringboot.dynamodb.support.Keys.simpleTable;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;

@Configuration(proxyBeanMethods = false)
class ReviewsSchema {

    static final String EMBEDDED = "businesses-embedded";
    static final String BUSINESSES = "businesses";
    static final String REVIEWS = "reviews";

    /** embedded-reviews: one item per business, its reviews in a list attribute. */
    @Bean
    CreateTableRequest businessesEmbeddedTable() {
        return simpleTable(EMBEDDED, "business_id");
    }

    /** separate-reviews: a small item per business... */
    @Bean
    CreateTableRequest businessesTable() {
        return simpleTable(BUSINESSES, "business_id");
    }

    /** ...and one item per review, in the business's partition, sorted by review id (UUIDv7, so by time). */
    @Bean
    CreateTableRequest reviewsTable() {
        return compositeTable(REVIEWS, "business_id", "review_id");
    }
}
