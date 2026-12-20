package com.engineeringwithspringboot.newsfeed.posts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.InstantSource;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.QueryResponse;

/**
 * Building a feed on read is a query per account followed. Whoever gave up waiting doesn't stop it, so without a limit
 * the work of an overload piles up: post-service ran out of memory, and with it went everybody's posts.
 */
@Timeout(20)
class PostStoreLoadTest {

    private final DynamoDbClient dynamoDb = mock(DynamoDbClient.class);
    private final PostStore store = new PostStore(dynamoDb, null, InstantSource.system(), 2);

    @Test
    @SuppressWarnings("unchecked")
    void feedsBeyondTheLimitAreRefusedAndNotPiledUp() {
        var running = new AtomicInteger();
        var most = new AtomicInteger();
        var slowDatabase = new CountDownLatch(1);
        when(dynamoDb.query(any(Consumer.class))).thenAnswer(call -> {
            most.accumulateAndGet(running.incrementAndGet(), Math::max);
            slowDatabase.await();
            running.decrementAndGet();
            return QueryResponse.builder().items(List.of()).build();
        });
        var authors = IntStream.range(0, 1_000).mapToObj(i -> "author-" + i).toList();
        var accepted = IntStream.range(0, 2)
                .mapToObj(i -> CompletableFuture.supplyAsync(() -> store.byAuthors(authors, null, 20))).toList();
        await().until(() -> running.get() == 2 * PostStore.QUERIES_AT_ONCE);

        assertThatThrownBy(() -> store.byAuthors(authors, null, 20)).isInstanceOf(PostStore.TooBusy.class);
        assertThat(most).as("queries at once").hasValue(2 * PostStore.QUERIES_AT_ONCE);

        slowDatabase.countDown();
        accepted.forEach(feed -> assertThat(feed.join()).isEmpty());
        assertThat(store.byAuthors(authors, null, 20)).as("and then there is room again").isEmpty();
    }
}
