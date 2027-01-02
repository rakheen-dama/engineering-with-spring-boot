package com.engineeringwithspringboot.showcase.instagram.follow.relay;

import static com.engineeringwithspringboot.showcase.instagram.follow.support.Dynamo.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.instagram.follow.support.Dynamo;
import com.engineeringwithspringboot.showcase.instagram.follow.support.Queues;
import com.engineeringwithspringboot.showcase.instagram.follow.support.Seen;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.Record;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;
import software.amazon.awssdk.services.dynamodb.model.ShardIteratorType;
import software.amazon.awssdk.services.dynamodb.model.StreamViewType;
import software.amazon.awssdk.services.dynamodb.streams.DynamoDbStreamsClient;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.BatchResultErrorEntry;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.SendMessageBatchResponse;

/** Gap 4: every row reaches the queue, each once as long as nobody dies, and nobody sends from a shard that isn't theirs any more. */
@ExtendWith(OutputCaptureExtension.class)
class StreamRelayTest {

    private static final CreateTableRequest THINGS = CreateTableRequest.builder().tableName("things").billingMode(BillingMode.PAY_PER_REQUEST)
            .attributeDefinitions(AttributeDefinition.builder().attributeName("id").attributeType(ScalarAttributeType.S).build())
            .keySchema(KeySchemaElement.builder().attributeName("id").keyType(KeyType.HASH).build())
            .streamSpecification(s -> s.streamEnabled(true).streamViewType(StreamViewType.NEW_IMAGE)).build();

    private final String key = "relay" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);       // tables of its own
    private final DynamoDbClient dynamoDb = Dynamo.client(key);
    private final DynamoDbStreamsClient streams = Dynamo.streams(key);
    private final List<StreamRelay> relays = new ArrayList<>();
    private String queue;

    @BeforeEach
    void create() {
        Dynamo.create(dynamoDb, THINGS, StreamRelay.positions());
        queue = Queues.create(key);
    }

    @AfterEach
    void stop() {
        relays.stream().filter(StreamRelay::isRunning).forEach(StreamRelay::stop);
        dynamoDb.close();
        streams.close();
    }

    @Test
    void everyNewRowIsSentWithItsTrace() {
        relay(Queues.sqs(), InstantSource.system());
        write(0, 25);
        dynamoDb.putItem(b -> b.tableName("things").item(row("id", "traced", "traceparent", "00-aa-bb-01")));

        var sent = awaitSent(26);
        assertThat(ids(sent)).containsExactlyInAnyOrderElementsOf(names(0, 25, "traced"));
        assertThat(sent).allSatisfy(message -> {
            var trace = message.messageAttributes().get("traceparent");
            assertThat(trace == null ? null : trace.stringValue()).isEqualTo(message.body().equals("traced") ? "00-aa-bb-01" : null);
        });
    }

    @Test
    void twoRelaysOnOneShardSendEachRowOnce() {
        var go = new CountDownLatch(1);
        for (int i = 0; i < 2; i++) {
            relay(Queues.sqs(), InstantSource.system(), () -> go.getCount() == 0);
        }
        go.countDown();
        write(0, 60);
        var sent = awaitSent(60);
        stopAll();                                                          // both have finished what they had
        sent.addAll(Queues.take(queue));
        assertThat(ids(sent)).containsExactlyInAnyOrderElementsOf(names(0, 60));
    }

    @Test
    void whoStopsGivesItsShardsBack() {
        var one = relay(Queues.sqs(), InstantSource.system());
        write(0, 5);
        var sent = awaitSent(5);
        var clockOfTheOther = new AtomicInteger();
        relay(Queues.sqs(), () -> {
            clockOfTheOther.incrementAndGet();
            return Instant.now();
        });
        await().atMost(Duration.ofSeconds(10)).until(() -> clockOfTheOther.get() > 3);           // it has looked, and waits
        one.stop();
        long stopped = System.nanoTime();
        write(5, 10);
        sent.addAll(awaitSent(5));
        assertThat(Duration.ofNanos(System.nanoTime() - stopped)).as("without waiting for the lease to run out").isLessThan(ShardLeases.LEASE);
        stopAll();
        sent.addAll(Queues.take(queue));
        assertThat(ids(sent)).containsExactlyInAnyOrderElementsOf(names(0, 10));
    }

    /** Killed, it gives nothing back. */
    @Test
    void aDeadRelaysShardIsTakenOnceItsLeaseHasRunOut() {
        var shard = streams.describeStream(b -> b.streamArn(dynamoDb.describeTable(t -> t.tableName("things")).table().latestStreamArn()))
                .streamDescription().shards().getFirst().shardId();
        var now = Instant.parse("2027-01-02T10:00:00Z");
        var clock = new SettableClock(now);
        dynamoDb.putItem(b -> b.tableName("stream-positions").item(Map.of("shard", AttributeValue.fromS(shard),
                "lease_owner", AttributeValue.fromS("dead"), "lease_until", AttributeValue.fromN(Long.toString(now.plusSeconds(10).toEpochMilli())))));
        write(0, 3);

        var looked = new AtomicInteger();
        relay(Queues.sqs(), clock, () -> looked.incrementAndGet() > 0);
        clock.set(now.plusSeconds(5));
        int before = looked.get();
        await().atMost(Duration.ofSeconds(10)).until(() -> looked.get() > before + 3);
        assertThat(Queues.take(queue)).isEmpty();

        clock.set(now.plusSeconds(11));
        assertThat(ids(awaitSent(3))).containsExactlyInAnyOrderElementsOf(names(0, 3));
    }

    /** It stood still in the middle of a batch for longer than its lease: the rest of what it had read is somebody else's to send. */
    @Test
    void whoLostItsLeaseForgetsWhatItHadRead() throws Exception {
        var sending = new CountDownLatch(1);
        var goOn = new CountDownLatch(1);
        var batches = new AtomicInteger();
        var slow = Seen.client(SqsClient.class, Queues.sqs(), (method, arguments, real) -> {
            if (method.equals("sendMessageBatch") && batches.incrementAndGet() == 1) {
                sending.countDown();
                goOn.await(30, TimeUnit.SECONDS);
            }
            return real.go();
        });
        write(0, 35);
        try {
            var stuck = relay(slow, InstantSource.system());
            assertThat(sending.await(10, TimeUnit.SECONDS)).isTrue();
            relay(Queues.sqs(), InstantSource.offset(InstantSource.system(), Duration.ofSeconds(11)));      // for it, that lease has run out
            var sent = awaitSent(35);
            assertThat(ids(sent)).containsExactlyInAnyOrderElementsOf(names(0, 35));
            var position = lastRecord();
            await("its last save comes after the queue has everything").atMost(Duration.ofSeconds(10)).until(() -> position.equals(position()));

            goOn.countDown();
            await().atMost(Duration.ofSeconds(10)).until(() -> !Queues.take(queue).isEmpty());
            stuck.stop();
            assertThat(batches).as("the one that was on its way, and no other").hasValue(1);
            assertThat(Queues.take(queue)).isEmpty();
            assertThat(position()).as("who holds the lease says how far").isEqualTo(position);
        } finally {
            goOn.countDown();
        }
    }

    @Test
    void aBatchTakenInPartIsSentAgain() {
        var refused = new AtomicBoolean();
        var picky = Seen.client(SqsClient.class, Queues.sqs(), (method, arguments, real) -> {
            if (method.equals("sendMessageBatch") && refused.compareAndSet(false, true)) {
                assertThat(Dynamo.rows(dynamoDb, "stream-positions")).noneSatisfy(row -> assertThat(row).containsKey("position"));
                return SendMessageBatchResponse.builder().failed(BatchResultErrorEntry.builder().id("0").code("Busy").build()).build();
            }
            return real.go();
        });
        write(0, 3);
        relay(picky, InstantSource.system());
        assertThat(ids(awaitSent(3))).containsExactlyInAnyOrderElementsOf(names(0, 3));
        assertThat(refused).isTrue();
    }

    /** Nobody would notice that the relay has ended: not even an Error ends it. */
    @Test
    void anErrorDoesNotEndIt() {
        var failed = new AtomicBoolean();
        var broken = Seen.client(SqsClient.class, Queues.sqs(), (method, arguments, real) -> {
            if (method.equals("sendMessageBatch") && failed.compareAndSet(false, true)) {
                throw new OutOfMemoryError("for this test");
            }
            return real.go();
        });
        write(0, 3);
        relay(broken, InstantSource.system());
        assertThat(ids(awaitSent(3))).containsExactlyInAnyOrderElementsOf(names(0, 3));
        assertThat(failed).isTrue();
    }

    @Test
    void withoutTheQueueItWaitsAndLosesNothing(CapturedOutput output) {
        var late = key + "-late";
        relays.add(new StreamRelay(dynamoDb, streams, Queues.sqs(), InstantSource.system(), "things", late, () -> true, StreamRelayTest::message));
        relays.getLast().start();
        write(0, 3);
        await().atMost(Duration.ofSeconds(10)).until(() -> output.getAll().contains("the queue " + late + " isn't answering"));
        assertThat(position()).isNull();

        queue = Queues.create(late);
        assertThat(ids(awaitSent(3))).containsExactlyInAnyOrderElementsOf(names(0, 3));
        assertThat(output.getAll().split("the queue " + late + " isn't answering", -1)).as("one line").hasSize(2);
    }

    /** After a stop, from the saved position: nothing twice, and nothing of the meantime is lost. */
    @Test
    void theNextStartGoesOnWhereThisOneEnded() {
        relay(Queues.sqs(), InstantSource.system());
        write(0, 12);
        var sent = awaitSent(12);
        stopAll();
        write(12, 20);
        relay(Queues.sqs(), InstantSource.system());
        sent.addAll(awaitSent(8));
        stopAll();
        sent.addAll(Queues.take(queue));
        assertThat(ids(sent)).containsExactlyInAnyOrderElementsOf(names(0, 20));
    }

    /** A paused context stops its beans and starts the same ones again. */
    @Test
    void theSameOneStartsAgain() {
        var relay = relay(Queues.sqs(), InstantSource.system());
        write(0, 5);
        var sent = awaitSent(5);
        for (int i = 1; i <= 2; i++) {
            relay.stop();
            assertThat(relay.isRunning()).isFalse();
            write(5 * i, 5 * i + 5);
            relay.start();
            assertThat(relay.isRunning()).isTrue();
            sent.addAll(awaitSent(5));
        }
        stopAll();
        sent.addAll(Queues.take(queue));
        assertThat(ids(sent)).containsExactlyInAnyOrderElementsOf(names(0, 15));
    }

    /** Its last send hangs for longer than stopping waits: what was started before it ended isn't disturbed by it, or the other way round. */
    @Test
    void startedAgainWhileTheLastRunStillHangs() throws Exception {
        var sending = new CountDownLatch(1);
        var goOn = new CountDownLatch(1);
        var batches = new AtomicInteger();
        var slow = Seen.client(SqsClient.class, Queues.sqs(), (method, arguments, real) -> {
            if (method.equals("sendMessageBatch") && batches.incrementAndGet() == 1) {
                sending.countDown();
                goOn.await(40, TimeUnit.SECONDS);
            }
            return real.go();
        });
        write(0, 25);
        try {
            var relay = relay(slow, InstantSource.system());
            assertThat(sending.await(10, TimeUnit.SECONDS)).isTrue();
            relay.stop();
            relay.start();
            var sent = awaitSent(25);                                      // once the hanging run's lease has run out
            goOn.countDown();
            await().atMost(Duration.ofSeconds(10)).until(() -> sent.addAll(Queues.take(queue)));
            stopAll();
            sent.addAll(Queues.take(queue));
            assertThat(sent).as("the batch that hung, twice").hasSize(35);
            assertThat(new HashSet<>(ids(sent))).containsExactlyInAnyOrderElementsOf(names(0, 25));
        } finally {
            goOn.countDown();
        }
    }

    /** All tables of a DynamoDB Local count their changes together, and an iterator of a quiet one gets too old: that is no loss. */
    @Test
    void aQuietTableAmongBusyOnes() {
        Dynamo.create(dynamoDb, THINGS.toBuilder().tableName("busy").build());
        relay(Queues.sqs(), InstantSource.system());
        write(0, 2);
        var sent = awaitSent(2);
        for (int round = 1; round <= 3; round++) {
            for (int i = 0; i < 200; i++) {
                var id = round + "-" + i;
                dynamoDb.putItem(b -> b.tableName("busy").item(row("id", id)));
            }
            if (round == 2) {
                stopAll();
                relay(Queues.sqs(), InstantSource.system());
            }
            write(2 * round, 2 * round + 2);
            sent.addAll(awaitSent(2));
        }
        stopAll();
        sent.addAll(Queues.take(queue));
        assertThat(ids(sent)).containsExactlyInAnyOrderElementsOf(names(0, 8));
    }

    private StreamRelay relay(SqsClient sqs, InstantSource clock) {
        return relay(sqs, clock, () -> true);
    }

    private StreamRelay relay(SqsClient sqs, InstantSource clock, java.util.function.BooleanSupplier there) {
        var relay = new StreamRelay(dynamoDb, streams, sqs, clock, "things", key, there, StreamRelayTest::message);
        relays.add(relay);
        relay.start();
        return relay;
    }

    private void stopAll() {
        relays.forEach(StreamRelay::stop);
    }

    private static Optional<com.engineeringwithspringboot.showcase.instagram.follow.relay.Message> message(Record record) {
        var row = record.dynamodb().newImage();
        return Optional.of(new com.engineeringwithspringboot.showcase.instagram.follow.relay.Message(row.get("id").s(),
                row.containsKey("traceparent") ? row.get("traceparent").s() : null));
    }

    private void write(int from, int to) {
        names(from, to).forEach(id -> dynamoDb.putItem(b -> b.tableName("things").item(row("id", id))));
    }

    private static List<String> names(int from, int to, String... more) {
        var names = new ArrayList<>(IntStream.range(from, to).mapToObj(i -> "row-" + i).toList());
        names.addAll(List.of(more));
        return names;
    }

    private List<Message> awaitSent(int atLeast) {
        var sent = new ArrayList<Message>();
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(50)).until(() -> {
            sent.addAll(Queues.take(queue));
            return sent.size() >= atLeast;
        });
        return sent;
    }

    private static List<String> ids(List<Message> messages) {
        return messages.stream().map(Message::body).toList();
    }

    private String position() {
        return Dynamo.rows(dynamoDb, "stream-positions").stream().filter(row -> row.containsKey("position")).map(row -> row.get("position").s())
                .findFirst().orElse(null);
    }

    /** Its place in the stream. */
    private String lastRecord() {
        var stream = dynamoDb.describeTable(b -> b.tableName("things")).table().latestStreamArn();
        var shard = streams.describeStream(b -> b.streamArn(stream)).streamDescription().shards().getLast().shardId();
        var start = streams.getShardIterator(b -> b.streamArn(stream).shardId(shard).shardIteratorType(ShardIteratorType.TRIM_HORIZON)).shardIterator();
        return streams.getRecords(b -> b.shardIterator(start)).records().getLast().dynamodb().sequenceNumber();
    }

    private static final class SettableClock implements InstantSource {
        private volatile Instant now;

        SettableClock(Instant now) {
            this.now = now;
        }

        void set(Instant now) {
            this.now = now;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
