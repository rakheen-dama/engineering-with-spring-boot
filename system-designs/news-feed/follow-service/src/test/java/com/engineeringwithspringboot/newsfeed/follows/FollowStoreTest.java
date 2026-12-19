package com.engineeringwithspringboot.newsfeed.follows;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromN;

import com.engineeringwithspringboot.newsfeed.follows.trace.TraceContexts;
import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.CancellationReason;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;

class FollowStoreTest {

    /** The follow that made the account a celebrity was saved, and the service died before saying so. It comes again. */
    @Test
    @SuppressWarnings("unchecked")
    void aRepeatedFollowMakesUpForAFlagThatWasNotSet() {
        var dynamoDb = mock(DynamoDbClient.class);
        when(dynamoDb.transactWriteItems(any(Consumer.class))).thenThrow(TransactionCanceledException.builder()
                .cancellationReasons(CancellationReason.builder().code("ConditionalCheckFailed").build(),
                        CancellationReason.builder().code("None").build()).build());
        when(dynamoDb.getItem(any(Consumer.class))).thenReturn(GetItemResponse.builder()
                .item(Map.of("followers", fromN("20"))).build());
        var store = new FollowStore(dynamoDb, new FlagOnAccount(dynamoDb, Duration.ofSeconds(5)), mock(TraceContexts.class),
                new FollowsProperties(FollowsProperties.Flag.ON_ACCOUNT, 20, null, null, null));

        assertThat(store.follow("twentieth", "star")).as("a new follow").isFalse();
        verify(dynamoDb).updateItem(any(Consumer.class));
    }
}
