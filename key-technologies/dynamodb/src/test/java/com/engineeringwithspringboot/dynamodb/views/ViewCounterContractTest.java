package com.engineeringwithspringboot.dynamodb.views;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.dynamodb.DynamoDbIntegrationTest;
import com.engineeringwithspringboot.dynamodb.Race;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 7: a burst of 5,000 views, treated as one second of a viral video. DynamoDB serves at most 1,000
 * write units per second per partition, and one partition key lives in one partition, so no partition key may
 * take more than 1,000 of the burst's write units. DynamoDB Local doesn't throttle, so the contract adds up the
 * write units DynamoDB reports per partition key and compares them with the limit (see the README).
 */
@DynamoDbIntegrationTest
public abstract class ViewCounterContractTest {

    static final int WORKERS = 50;
    static final int VIEWS_EACH = 100;
    static final int VIEWS = WORKERS * VIEWS_EACH;
    static final double PARTITION_WRITE_UNITS_PER_SECOND = 1_000;

    @Autowired Map<String, ViewCounter> strategies;

    protected abstract String strategy();

    ViewCounter counter() {
        return strategies.get(strategy());
    }

    @Test
    void aOneSecondBurstStaysWithinThePerPartitionWriteLimit() throws Exception {
        var video = "video-" + UUID.randomUUID();
        var unitsPerKey = new ConcurrentHashMap<String, Double>();

        Race.run(WORKERS, worker -> {
            for (int i = 0; i < VIEWS_EACH; i++) {
                var counted = counter().view(video);
                unitsPerKey.merge(counted.partitionKey(), counted.capacity(), Double::sum);
            }
        });

        assertThat(counter().count(video).value()).as("views counted").isEqualTo(VIEWS);
        assertThat(Collections.max(unitsPerKey.values()))
                .as("most write units on one partition key in a %,d-view burst; per key: %s", VIEWS, new TreeMap<>(unitsPerKey))
                .isLessThanOrEqualTo(PARTITION_WRITE_UNITS_PER_SECOND);
    }
}
