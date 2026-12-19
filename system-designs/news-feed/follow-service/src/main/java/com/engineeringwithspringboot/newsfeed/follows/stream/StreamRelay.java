package com.engineeringwithspringboot.newsfeed.follows.stream;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ExpiredIteratorException;
import software.amazon.awssdk.services.dynamodb.model.OperationType;
import software.amazon.awssdk.services.dynamodb.model.Shard;
import software.amazon.awssdk.services.dynamodb.model.ShardIteratorType;
import software.amazon.awssdk.services.dynamodb.model.TrimmedDataAccessException;
import software.amazon.awssdk.services.dynamodb.streams.DynamoDbStreamsClient;

/**
 * Reads a table's change stream and hands every new item on. DynamoDB writes the stream record together with the item,
 * so an item that is stored is always relayed, even if the process died right after storing it (episode 4b). On AWS a
 * Lambda trigger or EventBridge Pipes does this; here it is written out with the Streams API, as in
 * key-technologies/dynamodb, episode 8.
 *
 * <p>Delivery is at least once: after a crash between handing on and saving the position, items are handed on again.
 * Two instances of this service would each relay everything, which costs twice but changes nothing.
 */
public class StreamRelay implements SmartLifecycle {

    public static final String POSITIONS = "stream-positions";

    private static final Logger log = LoggerFactory.getLogger(StreamRelay.class);

    private final DynamoDbClient dynamoDb;
    private final DynamoDbStreamsClient streams;
    private final String table;
    private final Duration pollInterval;
    private final Consumer<Map<String, AttributeValue>> newItem;

    // used by the relay's own thread only
    private final Map<String, String> iterators = new HashMap<>();
    private final Set<String> finished = new HashSet<>();
    private String streamArn;

    private volatile boolean running;
    private Thread thread;

    public StreamRelay(DynamoDbClient dynamoDb, DynamoDbStreamsClient streams, String table, Duration pollInterval,
                       Consumer<Map<String, AttributeValue>> newItem) {
        this.dynamoDb = dynamoDb;
        this.streams = streams;
        this.table = table;
        this.pollInterval = pollInterval;
        this.newItem = newItem;
    }

    @Override
    public void start() {
        running = true;
        thread = Thread.ofPlatform().name("stream-relay-" + table).start(this::run);
    }

    @Override
    public void stop() {
        running = false;
        try {
            thread.join(Duration.ofSeconds(5));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void run() {
        while (running) {
            boolean busy = false;
            try {
                busy = pass();
            } catch (RuntimeException e) {
                // Start again from the saved positions, and look the stream up again: DynamoDB Local may have restarted.
                log.warn("relaying {} failed, trying again from the last position: {}", table, e.toString());
                iterators.clear();
                finished.clear();
                streamArn = null;
            }
            if (!busy) {
                sleep();
            }
        }
    }

    /** One look at every shard that can be read: a shard's parent comes first. True if there were records. */
    private boolean pass() {
        if (streamArn == null) {
            streamArn = dynamoDb.describeTable(b -> b.tableName(table)).table().latestStreamArn();
        }
        boolean busy = false;
        var shards = shards();
        var ids = shards.stream().map(Shard::shardId).toList();
        for (var shard : shards) {
            var id = shard.shardId();
            var parent = shard.parentShardId();
            if (finished.contains(id) || parent != null && ids.contains(parent) && !finished.contains(parent)) {
                continue;
            }
            try {
                busy |= read(id);
            } catch (ExpiredIteratorException | TrimmedDataAccessException stale) {
                iterators.remove(id);              // taken too long ago: ask again from the position next time
            }
        }
        return busy;
    }

    private boolean read(String shard) {
        var iterator = iterators.computeIfAbsent(shard, this::fromPosition);
        var answer = streams.getRecords(b -> b.shardIterator(iterator));
        for (var record : answer.records()) {
            if (record.eventName() == OperationType.INSERT) {
                newItem.accept(record.dynamodb().newImage());
            }
        }
        if (!answer.records().isEmpty()) {
            savePosition(shard, answer.records().getLast().dynamodb().sequenceNumber());
        }
        if (answer.nextShardIterator() == null) {
            finished.add(shard);
            iterators.remove(shard);
        } else {
            iterators.put(shard, answer.nextShardIterator());
        }
        return !answer.records().isEmpty();
    }

    private List<Shard> shards() {
        var all = new ArrayList<Shard>();
        String after = null;
        do {
            var start = after;
            var page = streams.describeStream(b -> b.streamArn(streamArn).exclusiveStartShardId(start)).streamDescription();
            all.addAll(page.shards());
            after = page.lastEvaluatedShardId();
        } while (after != null);
        return all;
    }

    private String fromPosition(String shard) {
        var item = dynamoDb.getItem(b -> b.tableName(POSITIONS).key(Map.of("shard", AttributeValue.fromS(shard)))
                .consistentRead(true)).item();
        if (item.isEmpty()) {
            return iterator(shard, ShardIteratorType.TRIM_HORIZON, null);
        }
        try {
            return iterator(shard, ShardIteratorType.AFTER_SEQUENCE_NUMBER, item.get("position").s());
        } catch (TrimmedDataAccessException gone) {
            log.error("shard {}: the records after the saved position are gone (streams keep 24 hours); some follows were "
                    + "never relayed", shard);
            return iterator(shard, ShardIteratorType.TRIM_HORIZON, null);
        }
    }

    private String iterator(String shard, ShardIteratorType type, String after) {
        return streams.getShardIterator(b -> b.streamArn(streamArn).shardId(shard).shardIteratorType(type)
                .sequenceNumber(after)).shardIterator();
    }

    private void savePosition(String shard, String position) {
        dynamoDb.putItem(b -> b.tableName(POSITIONS).item(Map.of(
                "shard", AttributeValue.fromS(shard), "position", AttributeValue.fromS(position))));
    }

    private void sleep() {
        try {
            Thread.sleep(pollInterval);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
