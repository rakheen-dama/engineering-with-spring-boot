package com.engineeringwithspringboot.showcase.instagram.follow.people;

import static com.engineeringwithspringboot.showcase.instagram.follow.Schema.ACCOUNTS;
import static com.engineeringwithspringboot.showcase.instagram.follow.Schema.CELEBRITIES;
import static com.engineeringwithspringboot.showcase.instagram.follow.Schema.LISTED;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromN;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromS;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.TransactionConflictException;

/** The table {@code accounts}: names, counts, who is popular and who is listed. The counts change with a follow ({@link Follows}). */
@Repository
class Accounts {

    private static final AttributeValue YES = fromS("yes");

    private final DynamoDbClient dynamoDb;

    Accounts(DynamoDbClient dynamoDb) {
        this.dynamoDb = dynamoDb;
    }

    /** Read consistently. */
    Optional<Account> find(String id) {
        var item = dynamoDb.getItem(b -> b.tableName(ACCOUNTS).key(Map.of("user_id", fromS(id))).consistentRead(true)).item();
        return item.isEmpty() ? Optional.empty() : Optional.of(account(item));
    }

    /** Everybody the People page shows, by id. */
    List<Account> listed() {
        return dynamoDb.queryPaginator(b -> b.tableName(ACCOUNTS).indexName(LISTED).keyConditionExpression("listed = :yes")
                .expressionAttributeValues(Map.of(":yes", YES))).items().stream().map(Accounts::account).toList();
    }

    Set<String> popular() {
        return dynamoDb.queryPaginator(b -> b.tableName(ACCOUNTS).indexName(CELEBRITIES).keyConditionExpression("celebrity = :yes")
                .expressionAttributeValues(Map.of(":yes", YES))).items().stream().map(i -> i.get("user_id").s())
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Never taken back: the posts made since were copied to nobody, so they can only be found on the account. */
    void becomesPopular(String id) {
        Contention.tryUntilDone(() -> {
            try {
                dynamoDb.updateItem(b -> b.tableName(ACCOUNTS).key(Map.of("user_id", fromS(id))).updateExpression("SET celebrity = :yes")
                        .expressionAttributeValues(Map.of(":yes", YES)));
                return true;
            } catch (TransactionConflictException somebodyFollowsThemJustNow) {
                return false;
            }
        });
    }

    /** Only if there is none with this id. */
    void open(String id, String name, boolean listed) {
        var account = new HashMap<>(Map.of("user_id", fromS(id), "name", fromS(name), "followers", fromN("0"), "following", fromN("0")));
        if (listed) {
            account.put("listed", YES);
        }
        try {
            dynamoDb.putItem(b -> b.tableName(ACCOUNTS).item(account).conditionExpression("attribute_not_exists(user_id)"));
        } catch (ConditionalCheckFailedException thereAlready) {
            // and keeps its counts
        }
    }

    private static Account account(Map<String, AttributeValue> item) {
        return new Account(item.get("user_id").s(), item.get("name").s(), Long.parseLong(item.get("followers").n()),
                Long.parseLong(item.get("following").n()), item.containsKey("celebrity"));
    }
}
