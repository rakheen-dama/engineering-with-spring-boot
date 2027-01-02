package com.engineeringwithspringboot.showcase.instagram.follow.relay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.instagram.follow.support.Dynamo;
import com.engineeringwithspringboot.showcase.instagram.follow.support.Queues;
import java.time.Duration;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.DescribeStreamRequest;
import software.amazon.awssdk.services.dynamodb.model.DescribeStreamResponse;
import software.amazon.awssdk.services.dynamodb.model.GetRecordsRequest;
import software.amazon.awssdk.services.dynamodb.model.GetRecordsResponse;
import software.amazon.awssdk.services.dynamodb.model.GetShardIteratorRequest;
import software.amazon.awssdk.services.dynamodb.model.GetShardIteratorResponse;
import software.amazon.awssdk.services.dynamodb.model.Record;
import software.amazon.awssdk.services.dynamodb.model.Shard;
import software.amazon.awssdk.services.dynamodb.model.ShardIteratorType;
import software.amazon.awssdk.services.dynamodb.model.TrimmedDataAccessException;
import software.amazon.awssdk.services.dynamodb.streams.DynamoDbStreamsClient;
import software.amazon.awssdk.services.sqs.model.Message;

/**
 * Shards that end, split and get too old. DynamoDB Local ends one every few hours, so the stream here is made up; the positions and the
 * queue are real.
 */
@ExtendWith(OutputCaptureExtension.class)
class ShardsTest {

    private final String key = "shards" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    private final DynamoDbClient dynamoDb = Dynamo.client(key);
    private final MadeUpStream stream = new MadeUpStream();
    private StreamRelay relay;
    private String queue;

    @BeforeEach
    void create() {
        Dynamo.create(dynamoDb, StreamRelay.positions(), StreamRelay.positions().toBuilder().tableName("things")
                .streamSpecification(s -> s.streamEnabled(true).streamViewType("NEW_IMAGE")).build());
        queue = Queues.create(key);
    }

    @AfterEach
    void stop() {
        if (relay != null) {
            relay.stop();
        }
        dynamoDb.close();
    }

    @Test
    void aShardIsReadOnlyAfterItsParentsEnd() {
        stream.shard("parent", null, "a");
        stream.shard("child", "parent", "b", "c");
        stream.end("child");
        stream.shard("orphan", "gone-long-ago", "d");
        start();
        var sent = new ArrayList<String>();
        await().atMost(Duration.ofSeconds(10)).until(() -> (sent.addAll(bodies()) || true) && sent.size() >= 2);
        int looks = stream.reads("parent");
        await().atMost(Duration.ofSeconds(10)).until(() -> stream.reads("parent") > looks + 15);          // it has looked around in the meantime
        assertThat(stream.reads("child")).isZero();

        stream.end("parent");
        await().atMost(Duration.ofSeconds(10)).until(() -> (sent.addAll(bodies()) || true) && sent.size() >= 4);
        assertThat(sent).containsExactlyInAnyOrder("a", "b", "c", "d");
        await().atMost(Duration.ofSeconds(5)).until(() -> row("child").containsKey("finished"));
        assertThat(row("parent")).containsKey("finished");
        assertThat(row("parent").get("position").s()).isEqualTo("parent-0");
    }

    @Test
    void recordsThatGotTooOldAreSaidToBeLostAndTheRestIsSent(CapturedOutput output) {
        dynamoDb.putItem(b -> b.tableName("stream-positions").item(Dynamo.row("shard", "old", "position", "trimmed")));
        stream.shard("old", null, "x", "y");
        start();
        var sent = new ArrayList<String>();
        await().atMost(Duration.ofSeconds(10)).until(() -> (sent.addAll(bodies()) || true) && sent.size() >= 2);
        assertThat(sent).containsExactlyInAnyOrder("x", "y");
        assertThat(output.getAll().split("records of things's stream are gone", -1)).as("one line").hasSize(2);
    }

    private void start() {
        relay = new StreamRelay(dynamoDb, stream, Queues.sqs(), InstantSource.system(), "things", key, () -> true,
                record -> Optional.of(new com.engineeringwithspringboot.showcase.instagram.follow.relay.Message(record.dynamodb().newImage().get("id").s(), null)));
        relay.start();
    }

    private List<String> bodies() {
        return Queues.take(queue).stream().map(Message::body).toList();
    }

    private Map<String, AttributeValue> row(String shard) {
        return dynamoDb.getItem(b -> b.tableName("stream-positions").key(Dynamo.row("shard", shard)).consistentRead(true)).item();
    }

    /** An iterator is {@code <shard>:<index>}, a sequence number {@code <shard>-<index>}. */
    private static final class MadeUpStream implements DynamoDbStreamsClient {

        private final List<Shard> shards = new CopyOnWriteArrayList<>();
        private final Map<String, List<Record>> records = new ConcurrentHashMap<>();
        private final Map<String, Integer> reads = new ConcurrentHashMap<>();
        private final Set<String> ended = ConcurrentHashMap.newKeySet();

        void shard(String id, String parent, String... rows) {
            var all = new ArrayList<Record>();
            for (int i = 0; i < rows.length; i++) {
                int number = i;
                all.add(Record.builder().eventName("INSERT")
                        .dynamodb(d -> d.sequenceNumber(id + "-" + number).newImage(Dynamo.row("id", rows[number]))).build());
            }
            records.put(id, all);
            shards.add(Shard.builder().shardId(id).parentShardId(parent).build());
        }

        void end(String id) {
            ended.add(id);
        }

        int reads(String id) {
            return reads.getOrDefault(id, 0);
        }

        @Override
        public DescribeStreamResponse describeStream(DescribeStreamRequest request) {
            return DescribeStreamResponse.builder().streamDescription(d -> d.shards(shards)).build();
        }

        @Override
        public GetShardIteratorResponse getShardIterator(GetShardIteratorRequest request) {
            if (request.shardIteratorType() == ShardIteratorType.TRIM_HORIZON) {
                return GetShardIteratorResponse.builder().shardIterator(request.shardId() + ":0").build();
            }
            if (request.sequenceNumber().equals("trimmed")) {
                throw TrimmedDataAccessException.builder().statusCode(400).message("too old").build();
            }
            int after = Integer.parseInt(request.sequenceNumber().substring(request.sequenceNumber().lastIndexOf('-') + 1));
            return GetShardIteratorResponse.builder().shardIterator(request.shardId() + ":" + (after + 1)).build();
        }

        @Override
        public GetRecordsResponse getRecords(GetRecordsRequest request) {
            var shard = request.shardIterator().split(":")[0];
            int from = Integer.parseInt(request.shardIterator().split(":")[1]);
            reads.merge(shard, 1, Integer::sum);
            boolean last = ended.contains(shard);
            var all = records.get(shard);
            return GetRecordsResponse.builder().records(all.subList(from, all.size()))
                    .nextShardIterator(last ? null : shard + ":" + all.size()).build();
        }

        @Override
        public String serviceName() {
            return "streams";
        }

        @Override
        public void close() {
        }
    }
}
