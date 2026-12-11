package com.engineeringwithspringboot.dynamodb.summaries;

import static com.engineeringwithspringboot.dynamodb.summaries.SummariesSchema.CHECKPOINTS;
import static com.engineeringwithspringboot.dynamodb.summaries.SummariesSchema.LOG;

import com.engineeringwithspringboot.dynamodb.summaries.SummariesSchema.StreamProperties;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ExpiredIteratorException;
import software.amazon.awssdk.services.dynamodb.model.GetRecordsResponse;
import software.amazon.awssdk.services.dynamodb.model.OperationType;
import software.amazon.awssdk.services.dynamodb.model.Record;
import software.amazon.awssdk.services.dynamodb.model.Shard;
import software.amazon.awssdk.services.dynamodb.model.ShardIteratorType;
import software.amazon.awssdk.services.dynamodb.model.TrimmedDataAccessException;
import software.amazon.awssdk.services.dynamodb.streams.DynamoDbStreamsClient;

/**
 * Episode 8: reads the {@code chat-log} stream and applies each new message to {@code chat-summaries}. This is
 * what a Lambda trigger or the Kinesis Client Library does for you on AWS, written out with the raw Streams API:
 * <ol>
 *   <li>DescribeStream lists the shards. A shard is a sequence of records; when it closes, child shards carry on,
 *       so a child is read only after its parent is finished.</li>
 *   <li>GetShardIterator starts reading a shard after the last checkpointed sequence number (or at its start).</li>
 *   <li>GetRecords returns records in order; each is applied, then its sequence number is checkpointed.</li>
 * </ol>
 * A crash between applying and checkpointing means the record is read again: delivery is at least once, so
 * applying is made idempotent ({@link ChatSummaries#addOnce}: a marker per message). One instance: there is no
 * lease per shard.
 */
@Component
public class StreamProjector implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(StreamProjector.class);

    private final DynamoDbClient dynamoDb;
    private final DynamoDbStreamsClient streams;
    private final ChatSummaries summaries;
    private final ProjectorHook hook;
    private final Duration pollInterval;

    // touched only by the projector's own thread
    private final Map<String, String> iterators = new HashMap<>();
    private final Set<String> finishedShards = new HashSet<>();
    private String streamArn;
    private String shardInHand;   // for the log line when a pass fails

    private final AtomicLong passes = new AtomicLong();
    private volatile long lastQuietPass = -1;
    private final AtomicLong applied = new AtomicLong();
    private final AtomicLong replaysRefused = new AtomicLong();
    private final AtomicLong restarts = new AtomicLong();

    private volatile boolean running;
    private Thread thread;

    StreamProjector(DynamoDbClient dynamoDb, DynamoDbStreamsClient streams, ChatSummaries summaries,
                    ProjectorHook hook, StreamProperties properties) {
        this.dynamoDb = dynamoDb;
        this.streams = streams;
        this.summaries = summaries;
        this.hook = hook;
        this.pollInterval = properties.pollInterval();
    }

    public record Stats(long applied, long replaysRefused, long restarts) {
    }

    public Stats stats() {
        return new Stats(applied.get(), replaysRefused.get(), restarts.get());
    }

    @Override
    public void start() {
        running = true;
        thread = Thread.ofVirtual().name("stream-projector").start(this::run);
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
            long pass = passes.get() + 1;
            boolean sawRecords;
            try {
                sawRecords = pass();
            } catch (RuntimeException e) {
                // A crash: forget everything held in memory and resume each shard from its checkpoint. The stream
                // is looked up again too: a recreated table (DynamoDB Local restarted) has a new one.
                log.warn("Stream projector failed on shard {} ({}); resuming from checkpoints", shardInHand, e.getMessage());
                restarts.incrementAndGet();
                iterators.clear();
                finishedShards.clear();
                streamArn = null;
                sleep(pollInterval);
                sawRecords = true;   // not a quiet pass: awaitDrained must not return on a failure
            }
            passes.set(pass);
            if (!sawRecords) {
                lastQuietPass = pass;
                sleep(pollInterval);
            }
        }
    }

    /** One look at every readable shard. True if any shard had records. */
    private boolean pass() {
        if (streamArn == null) streamArn = dynamoDb.describeTable(b -> b.tableName(LOG)).table().latestStreamArn();
        var shards = shards();
        var ids = shards.stream().map(Shard::shardId).toList();
        boolean sawRecords = false;
        for (var shard : shards) {
            var id = shard.shardId();
            var parent = shard.parentShardId();
            if (finishedShards.contains(id) || (parent != null && ids.contains(parent) && !finishedShards.contains(parent))) {
                continue;
            }
            shardInHand = id + (shard.sequenceNumberRange().endingSequenceNumber() == null ? " (open)" : " (closed)");
            var iterator = iterators.computeIfAbsent(id, this::iteratorFromCheckpoint);
            GetRecordsResponse response;
            try {
                response = streams.getRecords(b -> b.shardIterator(iterator));
            } catch (ExpiredIteratorException | TrimmedDataAccessException stale) {
                // The iterator no longer points at a readable record: it expired (15 minutes), or, on DynamoDB
                // Local, it was taken on an empty shard before writes to other tables moved the sequence numbers
                // on (README, fidelity). Ask again from the checkpoint next pass; this pass isn't quiet.
                iterators.remove(id);
                sawRecords = true;
                continue;
            }
            for (var record : response.records()) {
                apply(record);
                checkpoint(id, record.dynamodb().sequenceNumber());
                sawRecords = true;
            }
            if (response.nextShardIterator() == null) {   // the shard is closed and fully read
                finishedShards.add(id);
                iterators.remove(id);
            } else {
                iterators.put(id, response.nextShardIterator());
            }
        }
        return sawRecords;
    }

    private void apply(Record record) {
        if (record.eventName() != OperationType.INSERT) return;   // messages are only ever inserted
        var image = record.dynamodb().newImage();
        var chatId = image.get("chat_id").s();
        var seq = record.dynamodb().sequenceNumber();
        if (summaries.addOnce(chatId, image.get("message_id").s(), image.get("text").s())) applied.incrementAndGet();
        else replaysRefused.incrementAndGet();
        hook.afterApply(chatId, seq);
    }

    private List<Shard> shards() {
        var all = new ArrayList<Shard>();
        String after = null;
        do {
            var start = after;
            var description = streams.describeStream(b -> b.streamArn(streamArn).exclusiveStartShardId(start)).streamDescription();
            all.addAll(description.shards());
            after = description.lastEvaluatedShardId();
        } while (after != null);
        return all;
    }

    private String iteratorFromCheckpoint(String shardId) {
        var item = dynamoDb.getItem(b -> b.tableName(CHECKPOINTS).key(Map.of("shard_id", AttributeValue.fromS(shardId)))
                .consistentRead(true)).item();
        var checkpoint = item == null || item.isEmpty() ? null : item.get("seq").s();
        if (checkpoint == null) return iterator(shardId, ShardIteratorType.TRIM_HORIZON, null);
        try {
            return iterator(shardId, ShardIteratorType.AFTER_SEQUENCE_NUMBER, checkpoint);
        } catch (TrimmedDataAccessException gone) {
            // Stream records live 24 hours. A projector down for longer has lost the ones after its checkpoint;
            // carry on from the oldest left, and say so: the summaries need a rebuild from the table.
            log.error("Records after {} in shard {} are past the stream's retention; summaries may be missing messages",
                    checkpoint, shardId);
            return iterator(shardId, ShardIteratorType.TRIM_HORIZON, null);
        }
    }

    private String iterator(String shardId, ShardIteratorType type, String sequenceNumber) {
        return streams.getShardIterator(b -> b.streamArn(streamArn).shardId(shardId)
                .shardIteratorType(type).sequenceNumber(sequenceNumber)).shardIterator();
    }

    private void checkpoint(String shardId, String sequenceNumber) {
        dynamoDb.putItem(b -> b.tableName(CHECKPOINTS).item(Map.of(
                "shard_id", AttributeValue.fromS(shardId), "seq", AttributeValue.fromS(sequenceNumber))));
    }

    /**
     * Test barrier: returns once a whole pass that started after this call found no new records. DynamoDB Local
     * puts a record in the stream as part of the write, so by then every earlier write has been applied. (On AWS
     * a record can take a moment to appear, so this would not be a guarantee there.)
     */
    public void awaitDrained(Duration timeout) {
        long target = passes.get() + 2;   // the pass running now may have started before the caller's writes
        long deadline = System.nanoTime() + timeout.toNanos();
        while (lastQuietPass < target) {
            if (System.nanoTime() > deadline) throw new IllegalStateException("stream projector not drained after " + timeout);
            sleep(Duration.ofMillis(10));
        }
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
