package com.engineeringwithspringboot.dynamodb.views;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.dynamodb.DynamoDbIntegrationTest;
import com.engineeringwithspringboot.dynamodb.views.ViewsSchema.ViewProperties;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Episode 7: the two counters share a table, so their partition keys must never meet. */
@DynamoDbIntegrationTest
class CounterKeysTest {

    @Autowired Map<String, ViewCounter> counters;

    @Test
    void aSingleCounterVideoNamedLikeAShardIsNotPartOfASharedCount() {
        var video = "video-" + UUID.randomUUID();
        for (int shard = 0; shard < 10; shard++) counters.get("single-counter").view(video + "#" + shard);

        assertThat(counters.get("sharded-counter").count(video).value()).isZero();
        assertThat(counters.get("single-counter").count(video + "#0").value()).isEqualTo(1);
    }

    @Test
    void theShardCountFitsOneBatchGet() {
        assertThatThrownBy(() -> new ViewProperties(101)).hasMessageContaining("1-100");
        assertThatThrownBy(() -> new ViewProperties(0)).hasMessageContaining("1-100");
        assertThat(new ViewProperties(100).shards()).isEqualTo(100);
    }
}
