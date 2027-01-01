package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loancounter.support.App;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Kafka;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Postgres;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** The whole service, with its own clock, loops and settings: from a loan in Kafka to the boards. */
@ExtendWith(OutputCaptureExtension.class)
class ServiceTest {

    private static final String SNAPSHOTS = "service-test.snapshots";

    @Test
    void aLoanIsOnTheBoard(CapturedOutput output) throws Exception {
        var shards = Postgres.newShards(4);
        try (var app = new App("KAFKA_BOOTSTRAP_SERVERS=" + Kafka.shared().address(), "COUNTER_DB_PASSWORD=" + Postgres.PASSWORD,
                "COUNTER_DB_URLS=" + String.join(",", shards), "counter.topics.loans=service-test",
                "counter.topics.snapshots=" + SNAPSHOTS, "OPENING_FIGURES=" + Path.of("../contracts/data/opening.csv").toAbsolutePath().normalize());
             var producer = new KafkaProducer<>(Map.<String, Object>of("bootstrap.servers", Kafka.shared().address(), "transactional.id", "service-test"),
                     new StringSerializer(), new StringSerializer())) {
            await("the first publication").atMost(Duration.ofSeconds(40)).ignoreExceptions().until(() -> board("ever") != null);
            assertThat(board("ever").json().required("loans").asLong()).isEqualTo(278_673);
            assertThat(board("today").titles()).isEmpty();

            producer.initTransactions();
            producer.beginTransaction();
            var now = Instant.now().truncatedTo(ChronoUnit.SECONDS) + "";
            var record = new ProducerRecord<>("service-test", "hw-0001",
                    "{\"titleId\":\"hw-0001\",\"loanedAt\":\"" + now.replace("Z", ".000Z") + "\",\"receivedAt\":\"" + now.replace("Z", ".001Z") + "\"}");
            Map.of("request-key", "qa-1:key:" + "0f".repeat(16), "copy", UUID.randomUUID().toString(), "first", "1").forEach((name, value) ->
                    record.headers().add(name, value.getBytes(StandardCharsets.UTF_8)));
            producer.send(record);
            producer.commitTransaction();
            var answered = Instant.now();

            await("figures that go that far").atMost(Duration.ofSeconds(20)).until(() ->
                    Instant.parse(board("ever").json().required("countedUpTo").asString()).isAfter(answered));
            var first = Sent.all(SNAPSHOTS).stream().filter(sent -> sent.key().equals("board:ever"))
                    .filter(sent -> Instant.parse(sent.json().required("countedUpTo").asString()).isAfter(answered)).findFirst().orElseThrow();
            assertThat(first.json().required("incomplete").asBoolean()).as("a loan that can't be read").isFalse();
            assertThat(first.json().required("loans").asLong()).as("in the first figures that claim it").isEqualTo(278_674);
            assertThat(board("last-60-minutes").titles()).isEqualTo(Map.of("hw-0001", 1L));

            long revision = board("ever").revision();
            await("without a loan").atMost(Duration.ofSeconds(20)).until(() -> board("ever").revision() >= revision + 2);
            assertThat(app.context.getBean(MeterRegistry.class).get("counter.publication").timer().count()).isGreaterThanOrEqualTo(4);

            // A shard goes, and comes back: nobody touches the service, and it says each once.
            open(shards.get(2), false);
            await("a round that fails").atMost(Duration.ofSeconds(20)).until(() -> lines(output, "counting and publishing wait: shard 2 isn't answering") == 1);
            long last = board("ever").revision();
            open(shards.get(2), true);
            await("the next publication").atMost(Duration.ofSeconds(30)).until(() -> board("ever").revision() >= last + 2);
            assertThat(board("ever").json().required("loans").asLong()).isEqualTo(278_674);
            assertThat(lines(output, "counting and publishing wait: shard 2 isn't answering")).isEqualTo(1);
            await("that it is over").atMost(Duration.ofSeconds(20)).until(() -> lines(output, "counting and publishing go on") == 1);
        }
    }

    private static long lines(CapturedOutput output, String text) {
        return output.getOut().lines().filter(line -> line.contains(text)).count();
    }

    private static void open(String url, boolean open) throws SQLException {
        var name = url.substring(url.lastIndexOf('/') + 1);
        try (var connection = Postgres.as("postgres", "postgres", "postgres"); var statement = connection.createStatement()) {
            statement.execute("ALTER DATABASE " + name + " ALLOW_CONNECTIONS " + open);
            if (!open) {
                statement.execute("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '" + name + "'");
            }
        }
    }

    private static Sent board(String window) {
        return Sent.newest(SNAPSHOTS).get("board:" + window);
    }
}
