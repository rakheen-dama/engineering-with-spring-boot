package com.engineeringwithspringboot.newsfeed.follows;

import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/**
 * Episode 7b: a feed needs to know which of the accounts it follows are celebrities, because their posts have to be
 * fetched. This is where that is looked up.
 */
interface CelebrityFlag {

    /** Attributes to store with a new follow. */
    Map<String, AttributeValue> onNewFollow(BooleanSupplier followeeIsCelebrity);

    /** The celebrities {@code userId} follows. */
    List<String> followedBy(String userId);
}
