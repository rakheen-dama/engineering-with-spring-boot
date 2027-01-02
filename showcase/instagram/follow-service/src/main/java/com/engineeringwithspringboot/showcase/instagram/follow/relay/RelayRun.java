package com.engineeringwithspringboot.showcase.instagram.follow.relay;

import com.engineeringwithspringboot.showcase.instagram.follow.stores.StoreWatch;
import java.time.Duration;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.ExpiredIteratorException;
import software.amazon.awssdk.services.dynamodb.model.GetRecordsResponse;
import software.amazon.awssdk.services.dynamodb.model.Record;
import software.amazon.awssdk.services.dynamodb.model.Shard;
import software.amazon.awssdk.services.dynamodb.model.ShardIteratorType;
import software.amazon.awssdk.services.dynamodb.model.TrimmedDataAccessException;
import software.amazon.awssdk.services.dynamodb.streams.DynamoDbStreamsClient;
import software.amazon.awssdk.services.sqs.model.QueueDoesNotExistException;

/** {@link StreamRelay} from one start to the next stop, on a thread of its own. Everything it knows, its name on the leases too, ends with it. */
final class RelayRun implements Runnable {

    private static final Logger log = LoggerFactory.getLogger(StreamRelay.class);

    private static final Duration PAUSE = Duration.ofMillis(100);
    private static final Duration AFTER_A_FAILURE = Duration.ofMillis(500);
    /** How often it looks for new shards, and for those that somebody else has let go. */
    private static final Duration LOOK_AROUND = Duration.ofSeconds(1);
    private static final Duration KEEP = Duration.ofSeconds(3);
    private static final int RECORDS = 100;

    /** A shard this instance holds. */
    private static final class Reading {
        private final String shard;
        private String position;               // the last record sent, or null: from the oldest
        private String iterator;               // null: to be asked for
        private boolean fresh;                 // the iterator hasn't been used
        private long kept;                     // when its lease was last written

        Reading(String shard, String position, long kept) {
            this.shard = shard;
            this.position = position;
            this.kept = kept;
        }
    }

    private final DynamoDbClient dynamoDb;
    private final DynamoDbStreamsClient streams;
    private final ShardLeases leases;
    private final Outbox outbox;
    private final InstantSource clock;
    private final String table;
    private final BooleanSupplier tablesThere;
    private final Function<Record, Optional<Message>> message;
    private final CountDownLatch stopping = new CountDownLatch(1);

    // its own thread only
    private final Map<String, Reading> held = new LinkedHashMap<>();
    private final Set<String> finished = new HashSet<>();
    private String stream;
    private long lookedAround;
    private boolean failing;

    RelayRun(DynamoDbClient dynamoDb, DynamoDbStreamsClient streams, ShardLeases leases, Outbox outbox, InstantSource clock, String table,
             BooleanSupplier tablesThere, Function<Record, Optional<Message>> message) {
        this.dynamoDb = dynamoDb;
        this.streams = streams;
        this.leases = leases;
        this.outbox = outbox;
        this.clock = clock;
        this.table = table;
        this.tablesThere = tablesThere;
        this.message = message;
    }

    /** It ends after the batch that is on its way, and gives its leases back. */
    void stop() {
        stopping.countDown();
    }

    private boolean isStopping() {
        return stopping.getCount() == 0;
    }

    @Override
    public void run() {
        while (!pause(PAUSE)) {
            try {
                while (tablesThere.getAsBoolean() && pass() && !isStopping()) {
                    // there may be more
                }
                failing = false;
            } catch (RuntimeException | Error e) {             // nobody would notice that it has ended
                say(e);
                startAgain();
                pause(AFTER_A_FAILURE);
            }
        }
        giveBack();
    }

    /** One look at every shard that is ours. Whether there was anything. */
    private boolean pass() {
        if (isDue(lookedAround, LOOK_AROUND)) {
            lookAround();
        }
        for (var reading : List.copyOf(held.values())) {
            keepIfDue(reading);
        }
        boolean any = false;
        for (var reading : List.copyOf(held.values())) {
            any |= sendNext(reading);
        }
        return any;
    }

    /** Takes every shard that nobody holds and whose turn it is: a shard comes after its parent, or rows would be sent in the wrong order. */
    private void lookAround() {
        var shards = shards();
        var there = shards.stream().map(Shard::shardId).collect(Collectors.toSet());
        finished.retainAll(there);
        for (var gone : held.keySet().stream().filter(shard -> !there.contains(shard)).toList()) {
            lost(gone);
            held.remove(gone);
        }
        for (var shard : shards) {
            var id = shard.shardId();
            if (finished.contains(id) || held.containsKey(id) || isWaitingFor(shard.parentShardId(), there)) {
                continue;
            }
            var row = leases.look(id);
            if (row.finished()) {
                finished.add(id);
            } else if (row.free()) {
                long now = clock.millis();
                leases.take(id).filter(taken -> !taken.finished()).ifPresent(taken -> held.put(id, new Reading(id, taken.position(), now)));
            }
        }
        lookedAround = clock.millis();
    }

    private boolean isWaitingFor(String parent, Set<String> there) {
        return parent != null && there.contains(parent) && !finished.contains(parent);
    }

    private boolean sendNext(Reading reading) {
        if (held.get(reading.shard) != reading) {
            return false;
        }
        var answer = records(reading);
        if (answer == null) {
            return false;
        }
        var records = answer.records();
        for (int from = 0; from < records.size(); from += Outbox.BATCH) {
            if (isStopping() || !keepIfDue(reading)) {
                return false;
            }
            var batch = records.subList(from, Math.min(records.size(), from + Outbox.BATCH));
            outbox.send(batch.stream().map(message).flatMap(Optional::stream).toList());
            reading.position = batch.getLast().dynamodb().sequenceNumber();
            if (!keep(reading, reading.position)) {
                return false;
            }
        }
        reading.iterator = answer.nextShardIterator();
        if (reading.iterator == null && leases.finish(reading.shard)) {
            finished.add(reading.shard);
            lookedAround = 0;                                  // its children are next
        }
        if (reading.iterator == null) {
            held.remove(reading.shard);
        }
        return !records.isEmpty();
    }

    /** Null: the iterator was of no use; the next look asks for another one. */
    private GetRecordsResponse records(Reading reading) {
        try {
            if (reading.iterator == null) {
                reading.iterator = iterator(reading);
                reading.fresh = true;
            }
            var answer = streams.getRecords(b -> b.shardIterator(reading.iterator).limit(RECORDS));
            reading.fresh = false;
            return answer;
        } catch (ExpiredIteratorException e) {
            reading.iterator = null;
        } catch (TrimmedDataAccessException e) {
            // An iterator gets too old on a quiet shard. One that was just made from the position says that what follows is gone.
            if ((reading.iterator == null || reading.fresh) && reading.position != null) {
                lost(reading.shard);
                reading.position = null;
            }
            reading.iterator = null;
        }
        return null;
    }

    private String iterator(Reading reading) {
        return streams.getShardIterator(b -> b.streamArn(stream).shardId(reading.shard)
                .shardIteratorType(reading.position == null ? ShardIteratorType.TRIM_HORIZON : ShardIteratorType.AFTER_SEQUENCE_NUMBER)
                .sequenceNumber(reading.position)).shardIterator();
    }

    /** Also when the clock was set back. */
    private boolean isDue(long last, Duration every) {
        return Math.abs(clock.millis() - last) >= every.toMillis();
    }

    private boolean keepIfDue(Reading reading) {
        return !isDue(reading.kept, KEEP) || keep(reading, null);
    }

    /** False: the shard is somebody else's now, and what was read of it and not sent is theirs to send. */
    private boolean keep(Reading reading, String position) {
        long now = clock.millis();
        if (leases.keep(reading.shard, position)) {
            reading.kept = now;
            return true;
        }
        held.remove(reading.shard);
        return false;
    }

    private List<Shard> shards() {
        if (stream == null) {
            stream = dynamoDb.describeTable(b -> b.tableName(table)).table().latestStreamArn();
        }
        var all = new ArrayList<Shard>();
        String after = null;
        do {
            var start = after;
            var page = streams.describeStream(b -> b.streamArn(stream).exclusiveStartShardId(start)).streamDescription();
            all.addAll(page.shards());
            after = page.lastEvaluatedShardId();
        } while (after != null);
        return all;
    }

    /** From the saved positions, and with the stream looked up again: what this instance thought it knew may be wrong. */
    private void startAgain() {
        held.clear();
        finished.clear();
        stream = null;
        lookedAround = 0;
    }

    private void giveBack() {
        try {
            held.keySet().forEach(leases::giveBack);
        } catch (RuntimeException e) {
            log.info("the leases on {}'s stream weren't given back; they run out by themselves", table);
        }
    }

    private void lost(String shard) {
        log.error("records of {}'s stream are gone before they were sent (shard {}): it keeps them for 24 hours", table, shard);
    }

    /** A store that is away, and a queue that isn't there, have said so themselves. */
    private void say(Throwable e) {
        if (!failing && !StoreWatch.away(e) && !(e instanceof QueueDoesNotExistException)) {
            failing = true;
            log.error("relaying {} failed; tried again from the last position until it works", table, e);
        }
    }

    /** True: it is time to stop. */
    private boolean pause(Duration time) {
        try {
            return stopping.await(time.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            return true;
        }
    }
}
