package com.engineeringwithspringboot.showcase.uber.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.ride.support.Api;
import com.engineeringwithspringboot.showcase.uber.ride.support.Kafka;
import com.engineeringwithspringboot.showcase.uber.ride.support.RideTest;
import com.engineeringwithspringboot.showcase.uber.ride.support.Together;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.env.ConfigurableEnvironment;

/** A second instance on the same stores, with its own jobs. Whom a request reaches makes no difference. */
class TwoInstancesTest extends RideTest {

    @Autowired
    ConfigurableEnvironment environment;

    @Test
    void oneServiceInTwoProcesses() {
        var arguments = new ArrayList<>(List.of("--spring.config.name=" + RideApplication.CONFIG_NAME, "--server.port=0",
                "--management.server.port=0", "--LOG_FORMAT=", "--management.tracing.export.enabled=false"));
        for (var name : List.of("RIDE_DB_URL", "RIDE_DB_PASSWORD", "KAFKA_BOOTSTRAP_SERVERS", "LOCATION_URL", "CITY_URL", "GATEWAY_TO_RIDE_TOKEN",
                "MATCHING_TO_RIDE_TOKEN", "RIDE_TO_LOCATION_TOKEN", "RIDE_TO_CITY_TOKEN")) {
            arguments.add("--" + name + "=" + environment.getProperty(name));
        }
        try (var second = new SpringApplicationBuilder(RideApplication.class).run(arguments.toArray(String[]::new))) {
            var other = new Api(Integer.parseInt(second.getEnvironment().getProperty("local.server.port")));
            var rides = new ArrayList<UUID>();
            for (int round = 0; round < 5; round++) {
                var ada = rider();
                var body = "{\"fareId\": \"" + fare(ada) + "\"}";
                var answers = Together.run(10, i -> (i % 2 == 0 ? api : other).post(ada, "/api/rides", body).ok());
                assertThat(answers.stream().filter(answer -> answer.status() == 201)).hasSize(1);
                assertThat(count("SELECT count(*) FROM rides WHERE rider_id = ?", ada)).isEqualTo(1);
                rides.add(UUID.fromString(answers.getFirst().text("rideId")));
            }
            rides.forEach(ride -> db.sql("UPDATE rides SET match_by = this_moment() WHERE id = ?").param(ride).update());
            await("both sweeps").atMost(Duration.ofSeconds(5)).until(() -> rides.stream().allMatch(ride -> status(ride).equals("NO_DRIVERS")));
            await("both relays").atMost(Duration.ofSeconds(30)).until(() -> count("SELECT count(*) FROM outbox") == 0);
            for (var ride : rides) {
                assertThat(Kafka.shared().read("uber.ride-requests", ride.toString())).hasSize(1);
                assertThat(Kafka.shared().read("uber.ride-updates", ride.toString())).as("closed once").hasSize(1);
            }
        }
    }
}
