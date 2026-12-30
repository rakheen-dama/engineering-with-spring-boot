package com.engineeringwithspringboot.jobscheduler.schedule.watch;

import static com.engineeringwithspringboot.jobscheduler.schedule.aws.Items.instant;
import static com.engineeringwithspringboot.jobscheduler.schedule.aws.Items.n;
import static com.engineeringwithspringboot.jobscheduler.schedule.aws.Items.s;
import static com.engineeringwithspringboot.jobscheduler.schedule.aws.Items.string;

import com.engineeringwithspringboot.jobscheduler.schedule.Schema;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunKeys;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;

/** An item for each shard (its lease and its cursor) and one for each watcher that is alive. */
@Component
class ShardStore implements SmartLifecycle {

    record Lease(int shard, String owner, Instant until, Instant cursor, Instant polledAt) {
    }

    record State(List<Lease> shards, long watchersAlive) {
    }

    private static final String SHARD = "shard-";
    private static final String WATCHER = "watcher-";

    private final DynamoDbClient dynamoDb;
    private final RunKeys keys;
    private final InstantSource clock;
    private final ScheduleProperties properties;
    private volatile boolean running;

    ShardStore(DynamoDbClient dynamoDb, RunKeys keys, InstantSource clock, ScheduleProperties properties) {
        this.dynamoDb = dynamoDb;
        this.keys = keys;
        this.clock = clock;
        this.properties = properties;
    }

    /**
     * Before the first job is taken, whichever role gets there first: from now on no run may be overlooked, even if
     * the first watcher only starts hours later.
     */
    @Override
    public void start() {
        var cursor = clock.instant().minus(properties.slack());
        for (int shard = 0; shard < keys.shards(); shard++) {
            var item = Map.of("name", s(SHARD + shard), "cursor", n(cursor), "polled_at", n(0), "lease_until", n(0));
            quietly(() -> dynamoDb.putItem(b -> b.tableName(Schema.SHARDS).item(item)
                    .conditionExpression("attribute_not_exists(#name)").expressionAttributeNames(Map.of("#name", "name"))));
        }
        running = true;
    }

    State read(Instant now) {
        var leases = new ArrayList<Lease>();
        long alive = 0;
        for (var item : dynamoDb.scanPaginator(b -> b.tableName(Schema.SHARDS).consistentRead(true)).items()) {
            var name = string(item, "name");
            if (name.startsWith(SHARD)) {
                leases.add(new Lease(Integer.parseInt(name.substring(SHARD.length())), string(item, "owner"),
                        instant(item, "lease_until"), instant(item, "cursor"), instant(item, "polled_at")));
            } else if (instant(item, "lease_until").isAfter(now)) {
                alive++;
            }
        }
        return new State(leases, alive);
    }

    void alive(String watcher, Instant until) {
        dynamoDb.putItem(b -> b.tableName(Schema.SHARDS)
                .item(Map.of("name", s(WATCHER + watcher), "lease_until", n(until))));
    }

    /** Takes a shard nobody holds, or holds on to one's own. */
    boolean lease(int shard, String watcher, Instant now, Instant until) {
        return quietly(() -> update(shard, "SET #owner = :me, lease_until = :until",
                "lease_until <= :now OR #owner = :me", Map.of("#owner", "owner"),
                Map.of(":me", s(watcher), ":now", n(now), ":until", n(until))));
    }

    void release(int shard, String watcher) {
        quietly(() -> update(shard, "SET lease_until = :gone", "#owner = :me", Map.of("#owner", "owner"),
                Map.of(":me", s(watcher), ":gone", n(0))));
    }

    /** Only the shard's owner knows how far it has got. */
    void polled(int shard, String watcher, Instant polledAt, Instant cursor) {
        quietly(() -> update(shard, "SET polled_at = :polled, #cursor = :cursor", "#owner = :me",
                Map.of("#owner", "owner", "#cursor", "cursor"),
                Map.of(":me", s(watcher), ":polled", n(polledAt), ":cursor", n(cursor))));
    }

    private void update(int shard, String set, String condition, Map<String, String> names,
                        Map<String, AttributeValue> values) {
        dynamoDb.updateItem(b -> b.tableName(Schema.SHARDS).key(Map.of("name", s(SHARD + shard))).updateExpression(set)
                .conditionExpression(condition).expressionAttributeNames(names).expressionAttributeValues(values));
    }

    /** False if the condition didn't hold. */
    private static boolean quietly(Runnable conditionalWrite) {
        try {
            conditionalWrite.run();
            return true;
        } catch (ConditionalCheckFailedException somebodyElse) {
            return false;
        }
    }

    @Override
    public void stop() {
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** Before the web server and the watcher. */
    @Override
    public int getPhase() {
        return 0;
    }
}
