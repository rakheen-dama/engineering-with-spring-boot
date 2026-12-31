package com.engineeringwithspringboot.showcase.uber.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.ride.support.Api;
import com.engineeringwithspringboot.showcase.uber.ride.support.DatabaseLog;
import com.engineeringwithspringboot.showcase.uber.ride.support.Postgres;
import com.engineeringwithspringboot.showcase.uber.ride.support.RideTest;
import com.engineeringwithspringboot.showcase.uber.ride.support.Together;
import com.engineeringwithspringboot.showcase.uber.ride.support.Wire;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Gap 9: a database that is away or stands still is a 503 in time and never a 500, and one that is only crowded isn't called away. */
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class DatabaseTest extends RideTest {

    private static final String DATABASE = Postgres.another();
    private static final Wire WIRE = new Wire(Postgres.host(), Postgres.port());

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> Postgres.url(DATABASE, WIRE.port()));
    }

    @AfterAll
    static void close() throws IOException {
        WIRE.close();
    }

    @Autowired
    DataSource database;
    @Autowired
    DatabaseLog databaseLog;

    private final List<Supplier<Api.Reply>> requests = new ArrayList<>();

    /** Every question and every step there is. */
    private void everythingThereIsToAsk() {
        var ada = rider();
        var ben = rider();
        var dee = driver();
        var fare = fare(ben);
        var ride = ride(ada);
        var offer = offered(ride, dee);
        requests.addAll(List.of(() -> api.get(ada, "/api/me"), () -> api.put(ada, "/api/me", "{\"name\": \"Ada\"}"),
                () -> api.post(ada, "/api/fares", TRIP), () -> request(ben, fare), () -> api.get(ada, "/api/rides"),
                () -> api.get(ada, "/api/rides/current"), () -> api.get(ada, "/api/rides/" + ride), () -> api.get(dee, "/api/driver"),
                () -> api.post(dee, "/api/driver/back", null), () -> api.get(ada, "/api/dispatch/rides"), () -> offer(ride, offer, dee),
                () -> api.internal("POST", "/internal/rides/" + ride + "/give-up", null),
                () -> api.internal("POST", "/internal/drivers/taken", "{\"driverIds\": [\"dee\"]}"), () -> answer(dee, offer, "ACCEPT"),
                () -> cancel(ben, UUID.randomUUID(), "MATCHING"), () -> step(dee, UUID.randomUUID(), "pickup"), () -> withdraw(ride, offer)));
    }

    private void everyAnswerIsA503InTime(int each) {
        var codes = Together.run(requests.size() * each, i -> {
            long began = System.nanoTime();
            var answer = requests.get(i % requests.size()).get();
            assertThat(Duration.ofNanos(System.nanoTime() - began)).as("request %d", i % requests.size()).isLessThan(Duration.ofMillis(4_700));
            isProblem(answer, 503, "busy".equals(answer.code()) ? "busy" : "database-unavailable");
            return answer.code();
        });
        assertThat(codes).contains("database-unavailable");
    }

    @Test
    void awayAndBack(CapturedOutput output) throws Exception {
        everythingThereIsToAsk();
        try (var _ = Postgres.away(DATABASE)) {
            for (var request : requests) {
                isProblem(request.get(), 503, "database-unavailable");
            }
            assertThat(ready()).isFalse();
            assertThat(alive()).isTrue();
        }
        await().atMost(Duration.ofSeconds(20)).until(() -> ready() && output.getAll().contains("Postgres is back"));
        assertThat(requests.stream().map(request -> request.get().status())).allMatch(status -> status < 500);
        assertThat(output.getAll().split("Postgres isn't answering", -1)).as("one line when it goes").hasSize(2);
        assertThat(output.getAll()).doesNotContain(Postgres.PASSWORD, "unexpected error", "failed; it is tried again", "\tat ");
    }

    /**
     * Every connection stays open and nobody answers. The gateway gives up after 5 s. A single request: 3.5 s for the answer, or
     * 1 s for the check of a connection that has been idle.
     */
    @Test
    void standingStillAndGoingOn(CapturedOutput output) {
        everythingThereIsToAsk();
        var ada = rider();
        WIRE.freeze();
        try {
            long began = System.nanoTime();
            isProblem(api.get(ada, "/api/me"), 503, "database-unavailable");
            assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofMillis(4_000));
            everyAnswerIsA503InTime(3);
            assertThat(ready()).isFalse();
        } finally {
            WIRE.goOn();
        }
        await().atMost(Duration.ofSeconds(20)).until(this::ready);
        assertThat(requests.stream().map(request -> request.get().status())).allMatch(status -> status < 500);
        assertThat(output.getAll()).doesNotContain("unexpected error", "failed; it is tried again", "\tat ");
    }

    /** A lock that isn't there after 3 s, however many of them a step has to wait for. */
    @Test
    void lockedRows() throws SQLException {
        var ada = rider();
        var dee = driver();
        var ride = ride(ada);
        var offer = offered(ride, dee);
        for (var row : List.of("SELECT 1 FROM rides WHERE id = '" + ride + "' FOR UPDATE", "SELECT 1 FROM drivers WHERE driver_id = '" + dee + "' FOR UPDATE")) {
            try (var holder = Postgres.connect(DATABASE); var statement = holder.createStatement()) {
                holder.setAutoCommit(false);
                statement.execute(row);
                long began = System.nanoTime();
                isProblem(answer(dee, offer, "ACCEPT"), 503, "busy");
                assertThat(Duration.ofNanos(System.nanoTime() - began)).isBetween(Duration.ofMillis(2_900), Duration.ofMillis(4_000));
                holder.rollback();
            }
        }
        assertThat(status(ride) + " " + row(dee)).isEqualTo("MATCHING " + offer + " -");
        answer(dee, offer, "ACCEPT").ok();
    }

    @Test
    void crowded(CapturedOutput output) throws SQLException {
        var ada = rider();
        databaseLog.answered();                                      // whatever the other tests have done to it
        int before = output.getAll().length();
        var pool = database.unwrap(HikariDataSource.class);
        var taken = new ArrayList<Connection>();
        try {
            while (taken.size() < pool.getMaximumPoolSize()) {
                taken.add(pool.getConnection());
            }
            isProblem(api.get(ada, "/api/me"), 503, "busy");
            assertThat(ready()).as("the database is there").isTrue();
            // Long enough for every job to find no connection, more than once.
            await().during(Duration.ofSeconds(7)).atMost(Duration.ofSeconds(8)).until(() -> !output.getAll().substring(before).contains("Postgres"));
            assertThat(output.getAll().substring(before)).doesNotContain("\tat ");
            assertThat(output.getAll().substring(before).split("sending events", -1)).as("one line about the relay that waits").hasSize(2);
        } finally {
            for (var connection : taken) {
                connection.close();
            }
        }
        assertThat(api.get(ada, "/api/me").status()).isEqualTo(200);
        assertThat(output.getAll().substring(before)).doesNotContain("Postgres");
    }
}
