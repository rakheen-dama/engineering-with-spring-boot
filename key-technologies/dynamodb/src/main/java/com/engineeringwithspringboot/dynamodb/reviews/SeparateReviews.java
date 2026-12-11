package com.engineeringwithspringboot.dynamodb.reviews;

import static com.engineeringwithspringboot.dynamodb.reviews.ReviewItems.s;
import static com.engineeringwithspringboot.dynamodb.reviews.ReviewsSchema.BUSINESSES;
import static com.engineeringwithspringboot.dynamodb.reviews.ReviewsSchema.REVIEWS;

import com.engineeringwithspringboot.dynamodb.support.Capacity;
import com.engineeringwithspringboot.dynamodb.support.Read;
import com.engineeringwithspringboot.dynamodb.support.UuidV7;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.ReturnConsumedCapacity;

/**
 * Episode 4 ✅: the business item stays small and each review is an item of its own in the business's
 * partition. The header read costs one small item; a review write costs one review; the reviews are a Query
 * that reads only the page it returns.
 */
@Component("separate-reviews")
class SeparateReviews implements Businesses {

    private final DynamoDbClient dynamoDb;
    private final InstantSource clock;

    SeparateReviews(DynamoDbClient dynamoDb, InstantSource clock) {
        this.dynamoDb = dynamoDb;
        this.clock = clock;
    }

    @Override
    public void create(Business business) {
        dynamoDb.putItem(b -> b.tableName(BUSINESSES).item(ReviewItems.business(business)));
    }

    @Override
    public double addReview(String businessId, String author, int stars, String text) {
        var item = new HashMap<>(ReviewItems.review(new Review(UuidV7.next(clock), author, stars, text)));
        item.put("business_id", s(businessId));
        var response = dynamoDb.putItem(b -> b
                .tableName(REVIEWS)
                .item(item)
                .returnConsumedCapacity(ReturnConsumedCapacity.TOTAL));
        return Capacity.units(response.consumedCapacity());
    }

    @Override
    public Read<Optional<Business>> header(String businessId) {
        var response = dynamoDb.getItem(b -> b
                .tableName(BUSINESSES)
                .key(Map.of("business_id", s(businessId)))
                .returnConsumedCapacity(ReturnConsumedCapacity.TOTAL));
        var found = response.hasItem() && !response.item().isEmpty();
        return new Read<>(found ? Optional.of(ReviewItems.business(response.item())) : Optional.empty(),
                found ? 1 : 0, found ? 1 : 0, Capacity.units(response.consumedCapacity()));
    }

    @Override
    public Read<List<Review>> reviews(String businessId, int limit) {
        var response = dynamoDb.query(b -> b
                .tableName(REVIEWS)
                .keyConditionExpression("business_id = :business")
                .expressionAttributeValues(Map.of(":business", s(businessId)))
                .scanIndexForward(false)
                .limit(limit)
                .returnConsumedCapacity(ReturnConsumedCapacity.TOTAL));
        var reviews = response.items().stream().map(ReviewItems::review).toList();
        return new Read<>(reviews, response.count(), response.scannedCount(), Capacity.units(response.consumedCapacity()));
    }
}
