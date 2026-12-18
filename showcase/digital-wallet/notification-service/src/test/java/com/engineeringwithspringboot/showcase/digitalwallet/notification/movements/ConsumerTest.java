package com.engineeringwithspringboot.showcase.digitalwallet.notification.movements;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.digitalwallet.notification.support.NotificationTest;
import com.engineeringwithspringboot.showcase.digitalwallet.notification.support.Postgres;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

/** From the wallet's topic to what people are told, through a real Kafka. */
class ConsumerTest extends NotificationTest {

    private static final Instant NOON = Instant.parse("2026-12-17T12:00:00.123456Z");

    @Test
    void theContractsExamplesAreTold() throws Exception {
        var ada = "usr_0123456789abcdefABCDEFgh";
        for (var example : List.of("movement-transfer", "movement-cash-out-paid")) {
            send(ada, Files.readString(Path.of("../contracts/events/examples/" + example + ".json")));
        }
        awaitConsumed();

        assertThat(list(ada).path("items").valueStream().map(i -> i.path("text").asString())).containsExactly(
                "Your cash-out of 20.00 has been paid to your bank", "Ada paid you 30.00 · \"lunch\"");
    }

    @Test
    void eventsReadAgainFromTheStartOfTheTopicTellNobodyAnythingTwice() {
        var ben = newUser();
        for (int i = 0; i < 3; i++) {
            send(ben, paid("mv_" + random24(), ben, 100 + i, NOON.plusSeconds(i)));
        }
        awaitConsumed();
        call(HttpMethod.POST, ben, "/api/notifications/read");
        var before = list(ben);
        assertThat(before.path("items").size()).isEqualTo(3);

        readAgainFromTheStart();
        awaitConsumed();

        assertThat(list(ben)).as("the same three, stored when they were, and still read").isEqualTo(before);
    }

    /** The relay sends an event again when it couldn't note that it was sent, and the consumer may have been away. */
    @Test
    void theyAreInTheOrderTheMoneyMovedWithTheTimeItMoved() {
        var ben = newUser();
        var ids = new ArrayList<String>();
        for (int i = 0; i < 10; i++) {
            ids.add("mv_" + random24());
        }
        for (int i : new int[] {0, 1, 2, 5, 3, 4, 5, 6, 7, 8, 9}) {           // the sixth came early, and again
            send(ben, paid(ids.get(i), ben, 100, NOON.plusMillis(i / 2)));    // in pairs at the same moment
        }
        awaitConsumed();

        var told = list(ben);
        assertThat(movements(told).reversed()).containsExactly(ids.get(0), ids.get(1), ids.get(2), ids.get(3),
                ids.get(5), ids.get(4), ids.get(6), ids.get(7), ids.get(8), ids.get(9));
        var first = told.path("items").get(9);
        assertThat(first.path("occurredAt").asString()).isEqualTo(NOON.toString());
        assertThat(Instant.parse(first.path("storedAt").asString())).isAfter(NOON);
    }

    @Test
    void whatCannotBeReadIsSetAsideAsItCameAndTheRestGoesOn() {
        var ben = newUser();
        var good = "mv_" + random24();
        var fine = paid("mv_" + random24(), ben, 100, NOON);
        var unreadable = new ArrayList<byte[]>();
        unreadable.add(null);
        unreadable.add(new byte[] {(byte) 0xff, 0x00, (byte) 0xc3});           // not even text
        for (var text : List.of("", "not json", "null", "[]", "{}", fine.replace("\"transfer\"", "\"gift\""),
                fine.replace("100", "1.5"), fine.replace("100", "0"), fine.replace("usr_", "user-"),
                fine.replace("\"occurredAt\":\"2026-12", "\"occurredAt\":\"2026-13"), fine.replace("\"Ada\"", "null"),
                fine.replace("\"note\":null", "\"note\":\"a\\u0000b\""), fine + " trailing")) {
            unreadable.add(text.getBytes(UTF_8));
        }
        unreadable.forEach(value -> send(ben, value));
        send(ben, paid(good, ben, 250, NOON));                                  // same key: behind them in their partition

        awaitConsumed();
        assertThat(movements(list(ben))).containsExactly(good);
        var setAside = deadLetters(ben, unreadable.size());
        assertThat(setAside).extracting(r -> r.value() == null ? null : List.of(boxed(r.value())))
                .containsExactlyElementsOf(unreadable.stream().map(v -> v == null ? null : List.of(boxed(v))).toList());
        assertThat(new String(setAside.getLast().headers().lastHeader("reason").value(), UTF_8)).isNotBlank();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void aDatabaseThatIsGoneOnlyPausesIt(CapturedOutput output) throws Exception {
        var ben = newUser();
        var ids = new ArrayList<String>();
        try (var _ = Postgres.away("notification")) {
            for (int i = 0; i < 5; i++) {
                ids.add("mv_" + random24());
                send(ben, paid(ids.get(i), ben, 100, NOON.plusSeconds(i)));
            }
            assertThat(call(HttpMethod.GET, ben, "/api/notifications").getStatusCode().value()).isEqualTo(503);
            Thread.sleep(6000);                                                 // long enough for ten quick tries
        }
        awaitConsumed();

        assertThat(movements(list(ben)).reversed()).isEqualTo(ids);
        assertThat(deadLetters(ben, 0)).isEmpty();
        assertThat(output.getAll().lines().filter(line -> line.contains("movements: the database"))).hasSize(2);
    }

    private static Byte[] boxed(byte[] bytes) {
        var boxed = new Byte[bytes.length];
        for (int i = 0; i < bytes.length; i++) {
            boxed[i] = bytes[i];
        }
        return boxed;
    }

    /** This person's records in the dead-letter topic, in order. */
    private static List<ConsumerRecord<byte[], byte[]>> deadLetters(String user, int expected) {
        var found = new ArrayList<ConsumerRecord<byte[], byte[]>>();
        try (var consumer = new KafkaConsumer<>(Map.of("bootstrap.servers", KAFKA.getBootstrapServers(),
                "auto.offset.reset", "earliest"), new ByteArrayDeserializer(), new ByteArrayDeserializer())) {
            var partitions = List.of(new TopicPartition(DEAD_LETTERS, 0), new TopicPartition(DEAD_LETTERS, 1),
                    new TopicPartition(DEAD_LETTERS, 2));
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            await().during(Duration.ofMillis(500)).atMost(Duration.ofSeconds(15)).until(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(record -> {
                    if (new String(record.key(), UTF_8).equals(user)) {
                        found.add(record);
                    }
                });
                return found.size() >= expected;
            });
        }
        return found;
    }
}
