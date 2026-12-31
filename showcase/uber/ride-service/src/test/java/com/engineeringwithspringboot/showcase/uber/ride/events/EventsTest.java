package com.engineeringwithspringboot.showcase.uber.ride.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.ride.support.Api;
import com.engineeringwithspringboot.showcase.uber.ride.support.Contract;
import com.engineeringwithspringboot.showcase.uber.ride.support.Kafka;
import com.engineeringwithspringboot.showcase.uber.ride.support.Neighbours;
import com.engineeringwithspringboot.showcase.uber.ride.support.Postgres;
import com.engineeringwithspringboot.showcase.uber.ride.support.RideTest;
import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** contracts/events.md: what is told and what isn't, whatever happens to Kafka. With a Kafka and a database of its own. */
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
@TestPropertySource(properties = {"management.tracing.export.enabled=true", "TRACING_SAMPLING=1.0"})
class EventsTest extends RideTest {

    private static final String REQUESTS = "uber.ride-requests";
    private static final String UPDATES = "uber.ride-updates";
    private static final String DRIVERS = "uber.drivers";
    private static final String DATABASE = Postgres.another();
    private static final Kafka KAFKA = Kafka.notStarted();

    static {
        KAFKA.start();
    }

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> Postgres.url(DATABASE));
        registry.add("spring.kafka.bootstrap-servers", KAFKA::address);
        registry.add("OTLP_TRACES_ENDPOINT", () -> Neighbours.url() + "/v1/traces");
    }

    @AfterAll
    static void stop() {
        KAFKA.stop();
    }

    private long waiting() {
        return count("SELECT count(*) FROM outbox");
    }

    private void awaitSent() {
        await("the outbox to be empty").atMost(Duration.ofSeconds(60)).until(() -> waiting() == 0);
    }

    private static List<String> told(String topic, Object key, String schema) {
        return KAFKA.read(topic, key.toString()).stream().map(message -> {
            assertThat(SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                    .getSchema(Contract.read("events/" + schema + ".schema.json"), InputFormat.JSON).validate(message.value(), InputFormat.JSON)).isEmpty();
            return message.value();
        }).toList();
    }

    private static List<String> updates(Object ride) {
        return told(UPDATES, ride, "ride-update").stream().map(Api.JSON::readTree)
                .map(e -> e.required("type").asString() + " " + e.required("offerId").asString("-") + " " + e.required("driverId").asString("-")).toList();
    }

    private static List<String> states(String driver) {
        return told(DRIVERS, driver, "driver").stream().map(Api.JSON::readTree)
                .map(e -> (e.required("busy").asBoolean() ? "busy " : "free ") + e.required("version").asLong()).toList();
    }

    @Test
    void whatIsToldAndWhatIsNot() {
        var ada = rider();
        var dee = driver();
        var eli = driver();
        var trace = "0af7651916cd43dd8448eb211c80319c";
        var fare = fare(ada);
        var first = java.util.UUID.fromString(api.send("POST", GATEWAY, ada, "/api/rides", "{\"fareId\": \"" + fare + "\"}", "traceparent",
                "00-" + trace + "-b7ad6b7169203331-01").ok().text("rideId"));
        request(ada, fare).ok();
        withdraw(first, offered(first, eli)).ok();                       // not told
        ended(offered(first, eli), 1);                                   // not told
        var no = offered(first, dee);
        answer(dee, no, "DECLINE").ok();
        answer(dee, no, "DECLINE").ok();
        var open = offered(first, dee);
        cancel(ada, first, "MATCHING").ok();
        cancel(ada, first, "MATCHING").ok();

        var second = ride(ada);
        var yes = offered(second, dee);
        answer(dee, yes, "ACCEPT").ok();
        answer(dee, yes, "ACCEPT").ok();
        cancel(dee, second, "MATCHED").ok();                             // the search is over already: only the driver is told of
        api.post(dee, "/api/driver/back", null).ok();
        api.post(eli, "/api/driver/back", null).ok();

        var third = ride(ada);
        cancel(ada, third, "MATCHING").ok();
        var fourth = ride(ada);
        db.sql("UPDATE rides SET match_by = this_moment() WHERE id = ?").param(fourth).update();
        await().atMost(Duration.ofSeconds(5)).until(() -> status(fourth).equals("NO_DRIVERS"));
        awaitSent();

        assertThat(told(REQUESTS, first, "ride-request")).hasSize(1);
        var request = Api.JSON.readTree(told(REQUESTS, first, "ride-request").getFirst());
        assertThat(request.required("lat").asDouble()).isEqualTo(-26.2041);
        assertThat(request.required("lng").asDouble()).isEqualTo(28.448121);
        assertThat(request.required("matchBy")).isEqualTo(api.get(ada, "/api/rides/" + first).body().required("matchBy"));
        assertThat(Kafka.header(KAFKA.read(REQUESTS, first.toString()).getFirst(), "traceparent")).matches("00-" + trace + "-[0-9a-f]{16}-01");
        assertThat(updates(first)).containsExactly("DECLINED " + no + " " + dee, "CANCELLED " + open + " " + dee);
        assertThat(updates(second)).containsExactly("MATCHED " + yes + " " + dee);
        assertThat(updates(third)).containsExactly("CANCELLED - -");
        assertThat(updates(fourth)).containsExactly("NO_DRIVERS - -");
        assertThat(states(dee)).containsExactly("busy 1", "free 2", "free 2");
        assertThat(states(eli)).containsExactly("free 0");
    }

    @Test
    void theTopicsAreAsAgreed() throws Exception {
        awaitTopics();
        for (var topic : List.of(REQUESTS, UPDATES, DRIVERS)) {
            assertThat(KAFKA.ends(topic)).hasSize(4);
        }
        try (var admin = KAFKA.admin()) {
            var resource = new org.apache.kafka.common.config.ConfigResource(org.apache.kafka.common.config.ConfigResource.Type.TOPIC, DRIVERS);
            assertThat(admin.describeConfigs(List.of(resource)).all().get().get(resource).get("retention.ms").value()).isEqualTo("86400000");
        }
    }

    /** Requesting goes on as usual, no transaction stays open meanwhile, and everything is told in order. */
    @Test
    void kafkaGoesAndComesBack(CapturedOutput output) {
        var dee = driver();
        api.post(dee, "/api/driver/back", null).ok();
        awaitSent();
        KAFKA.kill();
        var rides = new ArrayList<java.util.UUID>();
        try {
            for (int i = 0; i < 4; i++) {
                var ada = rider();
                rides.add(matched(ada, dee));
                cancel(ada, rides.getLast(), "MATCHED").ok();
            }
            assertThat(waiting()).isEqualTo(16);
            assertThat(ready()).isTrue();
            noTransactionStaysOpen();
            assertThat(waiting()).isEqualTo(16);
        } finally {
            KAFKA.startAgain();
        }
        awaitSent();
        rides.forEach(ride -> {
            assertThat(new LinkedHashSet<>(told(REQUESTS, ride, "ride-request"))).hasSize(1);
            assertThat(new LinkedHashSet<>(updates(ride))).hasSize(1);
        });
        assertThat(new LinkedHashSet<>(states(dee))).containsExactly("free 0", "busy 1", "free 2", "busy 3", "free 4", "busy 5", "free 6", "busy 7", "free 8");
        assertThat(times(output, "Kafka isn't answering")).as("one line when it goes").isEqualTo(1);
        assertThat(times(output, "Kafka is back")).as("and one when it is back").isEqualTo(1);
        assertThat(output.getAll()).doesNotContain("\tat ", "28.448121");
    }

    /** The batch that met the outage ends; after that none is open for longer than a moment. */
    private void noTransactionStaysOpen() {
        await().atMost(Duration.ofSeconds(20)).during(Duration.ofSeconds(4)).pollInterval(Duration.ofMillis(50)).until(() -> count("""
                SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND usename = 'ride'
                AND now() - xact_start > interval '400 ms'""") == 0);
    }

    private void awaitTopics() {
        await().atMost(Duration.ofSeconds(20)).ignoreExceptions().until(() -> KAFKA.ends(REQUESTS).size() + KAFKA.ends(UPDATES).size() + KAFKA.ends(DRIVERS).size() == 12);
    }

    /** All of Kafka's data is lost while the service runs: it makes its topics again, as agreed, and nothing waits for a restart. */
    @Test
    void topicsThatAreLostAreMadeAgain() throws Exception {
        awaitSent();
        for (var lost : List.of(List.of(REQUESTS, UPDATES, DRIVERS), List.of(REQUESTS))) {
            try (var admin = KAFKA.admin()) {
                admin.deleteTopics(lost).all().get();
            }
            var ride = matched(rider(), driver());
            awaitSent();
            assertThat(told(REQUESTS, ride, "ride-request")).isNotEmpty();
            assertThat(updates(ride)).isNotEmpty();
            theTopicsAreAsAgreed();
        }
    }

    private static int times(CapturedOutput output, String text) {
        return output.getAll().split(text, -1).length - 1;
    }
}
