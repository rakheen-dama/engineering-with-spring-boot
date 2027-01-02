package com.engineeringwithspringboot.showcase.instagram.follow.people;

import static com.engineeringwithspringboot.showcase.instagram.follow.Schema.ACCOUNTS;
import static com.engineeringwithspringboot.showcase.instagram.follow.Schema.BY_FOLLOWEE;
import static com.engineeringwithspringboot.showcase.instagram.follow.Schema.FOLLOWS;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromN;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromS;

import com.engineeringwithspringboot.showcase.instagram.follow.support.Refused;
import com.engineeringwithspringboot.showcase.instagram.follow.support.Refused.Code;
import com.engineeringwithspringboot.showcase.instagram.follow.support.TraceContexts;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.CancellationReason;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;

/** The table {@code follows}. A follow and both counts change in one transaction, so the counts are always the rows'. */
@Repository
class Follows {

    private static final String NO = "ConditionalCheckFailed";
    private static final Set<String> TRY_AGAIN = Set.of("TransactionConflict", "ThrottlingError", "ProvisionedThroughputExceeded");

    /** @param next pass it as {@code after} to get the page that follows; null if this was the last one */
    record Page(List<String> personIds, String next) {
    }

    private final DynamoDbClient dynamoDb;
    private final TraceContexts traces;
    private final InstantSource clock;

    Follows(DynamoDbClient dynamoDb, TraceContexts traces, InstantSource clock) {
        this.dynamoDb = dynamoDb;
        this.traces = traces;
        this.clock = clock;
    }

    /** Following somebody twice is following them once. */
    void follow(String follower, String followee) {
        var follow = new HashMap<>(key(follower, followee));
        follow.put("followed_at", fromN(Long.toString(clock.millis())));
        var trace = traces.current();
        if (trace != null) {
            follow.put("traceparent", fromS(trace));
        }
        change(TransactWriteItem.builder().put(p -> p.tableName(FOLLOWS).item(follow)
                .conditionExpression("attribute_not_exists(follower_id)")).build(), follower, followee, "1");
    }

    void unfollow(String follower, String followee) {
        change(TransactWriteItem.builder().delete(d -> d.tableName(FOLLOWS).key(key(follower, followee))
                .conditionExpression("attribute_exists(follower_id)")).build(), follower, followee, "-1");
    }

    private void change(TransactWriteItem row, String follower, String followee, String by) {
        var all = List.of(row, count(followee, "followers", by), count(follower, "following", by));
        Contention.tryUntilDone(() -> write(all));
    }

    /** False: somebody else was changing one of the three rows. */
    private boolean write(List<TransactWriteItem> all) {
        try {
            dynamoDb.transactWriteItems(t -> t.transactItems(all));
            return true;
        } catch (TransactionCanceledException e) {
            var why = e.cancellationReasons().stream().map(CancellationReason::code).toList();
            if (NO.equals(why.get(0))) {
                return true;                                        // it is as they want it already
            }
            if (NO.equals(why.get(1))) {
                throw new Refused(Code.NOT_FOUND);
            }
            if (NO.equals(why.get(2))) {
                throw new Refused(Code.PERSON_UNKNOWN);
            }
            if (why.stream().anyMatch(TRY_AGAIN::contains)) {
                return false;
            }
            throw e;
        }
    }

    private static TransactWriteItem count(String person, String what, String by) {
        return TransactWriteItem.builder().update(u -> u.tableName(ACCOUNTS).key(Map.of("user_id", fromS(person)))
                .updateExpression("ADD " + what + " :by").conditionExpression("attribute_exists(user_id)")
                .expressionAttributeValues(Map.of(":by", fromN(by)))).build();
    }

    /** This moment: read consistently. */
    boolean follows(String follower, String followee) {
        return !dynamoDb.getItem(b -> b.tableName(FOLLOWS).key(key(follower, followee)).consistentRead(true)).item().isEmpty();
    }

    /** Everybody this person follows, read consistently. */
    Set<String> followedBy(String person) {
        return dynamoDb.queryPaginator(whomTheyFollow(person).build()).items().stream().map(i -> i.get("followee_id").s())
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Whom this person follows, by id, read consistently. */
    Page following(String person, String after, int limit) {
        return page(whomTheyFollow(person), "followee_id", after == null ? null : key(person, after), limit);
    }

    /** Who follows this person, by id: from the index, which may be a moment behind. */
    Page followers(String person, String after, int limit) {
        return page(QueryRequest.builder().tableName(FOLLOWS).indexName(BY_FOLLOWEE).keyConditionExpression("followee_id = :person")
                .expressionAttributeValues(Map.of(":person", fromS(person))), "follower_id", after == null ? null : key(after, person), limit);
    }

    private static QueryRequest.Builder whomTheyFollow(String person) {
        return QueryRequest.builder().tableName(FOLLOWS).keyConditionExpression("follower_id = :person")
                .expressionAttributeValues(Map.of(":person", fromS(person))).consistentRead(true);
    }

    /** One more than asked for tells whether this is the last page. */
    private Page page(QueryRequest.Builder query, String attribute, Map<String, AttributeValue> after, int limit) {
        var found = dynamoDb.query(query.exclusiveStartKey(after).limit(limit + 1).build()).items().stream()
                .map(i -> i.get(attribute).s()).toList();
        return found.size() <= limit ? new Page(found, null) : new Page(found.subList(0, limit), found.get(limit - 1));
    }

    static Map<String, AttributeValue> key(String follower, String followee) {
        return Map.of("follower_id", fromS(follower), "followee_id", fromS(followee));
    }
}
