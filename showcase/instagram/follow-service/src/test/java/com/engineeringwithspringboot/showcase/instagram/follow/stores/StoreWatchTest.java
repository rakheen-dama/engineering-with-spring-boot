package com.engineeringwithspringboot.showcase.instagram.follow.stores;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.exception.AbortedException;
import software.amazon.awssdk.core.exception.ApiCallTimeoutException;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;
import software.amazon.awssdk.services.sqs.model.SqsException;

/** "It can't now" is 503 and worth another try; "no" is neither. */
class StoreWatchTest {

    @Test
    void away() {
        assertThat(StoreWatch.away(SdkClientException.create("connection refused"))).isTrue();
        assertThat(StoreWatch.away(ApiCallTimeoutException.create(3_000))).isTrue();
        assertThat(StoreWatch.away(DynamoDbException.builder().statusCode(500).build())).isTrue();
        assertThat(StoreWatch.away(SqsException.builder().statusCode(503).build())).isTrue();
    }

    @Test
    void aNo() {
        assertThat(StoreWatch.away(ConditionalCheckFailedException.builder().statusCode(400).build())).isFalse();
        assertThat(StoreWatch.away(AbortedException.create("interrupted"))).as("we are stopping").isFalse();
        assertThat(StoreWatch.away(new IllegalStateException())).isFalse();
    }
}
