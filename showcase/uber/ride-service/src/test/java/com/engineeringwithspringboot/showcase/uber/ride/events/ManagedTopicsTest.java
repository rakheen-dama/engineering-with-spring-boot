package com.engineeringwithspringboot.showcase.uber.ride.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.ride.support.Api;
import com.engineeringwithspringboot.showcase.uber.ride.support.Kafka;
import com.engineeringwithspringboot.showcase.uber.ride.support.Postgres;
import com.engineeringwithspringboot.showcase.uber.ride.support.RideTest;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** Topics that are managed elsewhere (RIDE_CREATE_TOPICS=false): the service waits for them and makes none. */
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
@TestPropertySource(properties = {"RIDE_CREATE_TOPICS=false", "ride.topics.requests=managed.requests", "ride.topics.updates=managed.updates",
        "ride.topics.drivers=managed.drivers"})
class ManagedTopicsTest extends RideTest {

    private static final String REQUESTS = "managed.requests";
    private static final String UPDATES = "managed.updates";
    private static final String DRIVERS = "managed.drivers";
    private static final String DATABASE = Postgres.another();
    private static final Kafka KAFKA = Kafka.shared();

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> Postgres.url(DATABASE));
        make(REQUESTS);
        make(UPDATES);
        make(DRIVERS);
    }

    private static void make(String topic) {
        try (var admin = KAFKA.admin()) {
            await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(20)).ignoreExceptions().until(() -> {
                admin.createTopics(List.of(new NewTopic(topic, 4, (short) 1))).all().get();
                return true;
            });
        }
    }

    /**
     * Gap 11. One of the three topics is gone: nothing is sent, to the other two either, and no transaction waits for it. Once it
     * has been made again a surge goes out to it at once, and nothing gets stuck.
     */
    @Test
    void aTopicThatHasJustBeenMade(CapturedOutput output) throws Exception {
        for (int round = 0; round < 3; round++) {
            int nth = round;
            try (var admin = KAFKA.admin()) {
                admin.deleteTopics(List.of(DRIVERS)).all().get();
                surge(nth, 1);
                await("the relay has noticed").atMost(Duration.ofSeconds(20)).until(() -> times(output, "Kafka isn't answering") > nth);
                long before = total(UPDATES);
                surge(nth, 1_500);
                noTransactionStaysOpen();
                assertThat(total(UPDATES)).as("nothing before every leader answers").isEqualTo(before);
                assertThat(admin.listTopics().names().get()).as("not ours to make").doesNotContain(DRIVERS);
            }
            make(DRIVERS);
            await("a surge onto a new topic").atMost(Duration.ofSeconds(20)).until(() -> waiting() == 0);
            assertThat(times(output, "Kafka isn't answering")).as("the first try goes through").isEqualTo(nth + 1);
            for (int key = 0; key < 10; key++) {
                int of = key;
                assertThat(KAFKA.read(DRIVERS, "surge-" + nth + "-" + key).stream()
                        .map(m -> Api.JSON.readTree(m.value()).required("n").asInt()).filter(n -> n > 1))
                        .containsExactlyElementsOf(IntStream.rangeClosed(2, 1_500).filter(n -> n % 10 == of).boxed().toList());
            }
        }
    }

    private long waiting() {
        return count("SELECT count(*) FROM outbox");
    }

    private void noTransactionStaysOpen() {
        await().atMost(Duration.ofSeconds(20)).during(Duration.ofSeconds(6)).pollInterval(Duration.ofMillis(50)).until(() -> count("""
                SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND usename = 'ride'
                AND now() - xact_start > interval '400 ms'""") == 0);
    }

    private static int times(CapturedOutput output, String text) {
        return output.getAll().split(text, -1).length - 1;
    }

    private static long total(String topic) {
        return KAFKA.ends(topic).values().stream().mapToLong(Long::longValue).sum();
    }

    private void surge(int round, int events) {
        db.sql("""
                INSERT INTO outbox (topic, key, payload)
                SELECT topic, 'surge-' || ? || '-' || n % 10, '{"n": ' || n || '}'
                FROM generate_series(1, ?) AS n, unnest(ARRAY['managed.updates', 'managed.drivers']) AS topic ORDER BY n""").params(round, events).update();
    }
}
