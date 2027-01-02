package com.engineeringwithspringboot.showcase.instagram.follow.relay;

import java.time.Duration;
import java.time.InstantSource;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.springframework.context.SmartLifecycle;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.Record;
import software.amazon.awssdk.services.dynamodb.streams.DynamoDbStreamsClient;
import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * Sends what happens to a table to a queue (contracts/dynamodb.md, "The relay"). DynamoDB writes the stream's record together with the
 * row, so whatever was stored is sent, also if the service died right after storing it. Every instance runs one; a shard of the stream is
 * read by whoever holds its lease ({@link ShardLeases}).
 *
 * <p>At least once: the position is saved after the queue has taken a batch, so a crash in between sends that batch again. In the shard's
 * order, except for such repeats.
 *
 * <p>It can be started again after a stop: each start is a {@link RelayRun} of its own.
 */
public final class StreamRelay implements SmartLifecycle {

    private static final Duration LAST_BATCH = Duration.ofSeconds(9);
    /** Below the web server's: it stops after the last request, and sends what that wrote. */
    private static final int PHASE = DEFAULT_PHASE - 4096;

    private final DynamoDbClient dynamoDb;
    private final DynamoDbStreamsClient streams;
    private final SqsClient sqs;
    private final InstantSource clock;
    private final String table;
    private final String queue;
    private final BooleanSupplier tablesThere;
    private final Function<Record, Optional<Message>> message;

    private RelayRun run;
    private Thread thread;

    /**
     * @param tablesThere whether {@code table} and {@link #positions()} can be used yet
     * @param message     what to send about a record; empty: nothing
     */
    public StreamRelay(DynamoDbClient dynamoDb, DynamoDbStreamsClient streams, SqsClient sqs, InstantSource clock, String table, String queue,
                       BooleanSupplier tablesThere, Function<Record, Optional<Message>> message) {
        this.dynamoDb = dynamoDb;
        this.streams = streams;
        this.sqs = sqs;
        this.clock = clock;
        this.table = table;
        this.queue = queue;
        this.tablesThere = tablesThere;
        this.message = message;
    }

    /** The table it needs, to be created with the others. */
    public static CreateTableRequest positions() {
        return ShardLeases.table();
    }

    @Override
    public synchronized void start() {
        if (run != null) {
            return;
        }
        run = new RelayRun(dynamoDb, streams, new ShardLeases(dynamoDb, clock), new Outbox(sqs, queue), clock, table, tablesThere, message);
        thread = Thread.ofPlatform().name("relay-" + table).start(run);
    }

    /** What is on its way to the queue gets there; then the leases are given back, and another instance can go on at once. */
    @Override
    public synchronized void stop() {
        if (run == null) {
            return;
        }
        run.stop();
        try {
            thread.join(LAST_BATCH);                 // one that hangs for longer ends by itself, and its leases run out
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        run = null;
    }

    @Override
    public synchronized boolean isRunning() {
        return run != null;
    }

    @Override
    public int getPhase() {
        return PHASE;
    }
}
