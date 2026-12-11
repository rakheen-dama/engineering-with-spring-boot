package com.engineeringwithspringboot.dynamodb.reviews;

import static com.engineeringwithspringboot.dynamodb.reviews.ReviewItems.s;
import static com.engineeringwithspringboot.dynamodb.reviews.ReviewsSchema.EMBEDDED;

import com.engineeringwithspringboot.dynamodb.support.Capacity;
import com.engineeringwithspringboot.dynamodb.support.NotFound;
import com.engineeringwithspringboot.dynamodb.support.Read;
import com.engineeringwithspringboot.dynamodb.support.UuidV7;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.ReturnConsumedCapacity;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemResponse;

/**
 * Episode 4 ❌: the reviews live inside the business item, in a list. One GetItem shows the whole page, which
 * is why it is tempting. But DynamoDB reads and writes whole items: reading just the name (with a projection)
 * is charged for every review, appending a review is charged for the whole item, and an item can't pass 400 KB.
 */
@Component("embedded-reviews")
class EmbeddedReviews implements Businesses {

    private final DynamoDbClient dynamoDb;
    private final InstantSource clock;

    EmbeddedReviews(DynamoDbClient dynamoDb, InstantSource clock) {
        this.dynamoDb = dynamoDb;
        this.clock = clock;
    }

    @Override
    public void create(Business business) {
        dynamoDb.putItem(b -> b.tableName(EMBEDDED).item(ReviewItems.business(business)));
    }

    @Override
    public double addReview(String businessId, String author, int stars, String text) {
        var review = new Review(UuidV7.next(clock), author, stars, text);
        UpdateItemResponse response;
        try {
            response = dynamoDb.updateItem(b -> b
                    .tableName(EMBEDDED)
                    .key(Map.of("business_id", s(businessId)))
                    .updateExpression("SET reviews = list_append(if_not_exists(reviews, :none), :review)")
                    .conditionExpression("attribute_exists(business_id)")   // UpdateItem would otherwise create the item
                    .expressionAttributeValues(Map.of(
                            ":none", AttributeValue.fromL(List.of()),
                            ":review", AttributeValue.fromL(List.of(AttributeValue.fromM(ReviewItems.review(review))))))
                    .returnConsumedCapacity(ReturnConsumedCapacity.TOTAL));
        } catch (ConditionalCheckFailedException noBusiness) {
            throw new NotFound("business " + businessId);
        }
        return Capacity.units(response.consumedCapacity());
    }

    /** The projection trims the response to three attributes; the read is still charged for the whole item. */
    @Override
    public Read<Optional<Business>> header(String businessId) {
        var response = dynamoDb.getItem(b -> b
                .tableName(EMBEDDED)
                .key(Map.of("business_id", s(businessId)))
                .projectionExpression("business_id, #name, city")
                .expressionAttributeNames(Map.of("#name", "name"))
                .returnConsumedCapacity(ReturnConsumedCapacity.TOTAL));
        var found = response.hasItem() && !response.item().isEmpty();
        return new Read<>(found ? Optional.of(ReviewItems.business(response.item())) : Optional.empty(),
                found ? 1 : 0, found ? 1 : 0, Capacity.units(response.consumedCapacity()));
    }

    @Override
    public Read<List<Review>> reviews(String businessId, int limit) {
        var response = dynamoDb.getItem(b -> b
                .tableName(EMBEDDED)
                .key(Map.of("business_id", s(businessId)))
                .projectionExpression("reviews")
                .returnConsumedCapacity(ReturnConsumedCapacity.TOTAL));
        var all = response.hasItem() && response.item().containsKey("reviews")
                ? response.item().get("reviews").l().stream().map(v -> ReviewItems.review(v.m())).toList()
                : List.<Review>of();
        var newest = all.reversed().stream().limit(limit).toList();
        return new Read<>(newest, newest.size(), 1, Capacity.units(response.consumedCapacity()));
    }
}
