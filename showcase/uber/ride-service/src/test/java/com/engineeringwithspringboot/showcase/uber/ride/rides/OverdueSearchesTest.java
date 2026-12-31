package com.engineeringwithspringboot.showcase.uber.ride.rides;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.ride.support.Postgres;
import com.engineeringwithspringboot.showcase.uber.ride.support.RideTest;
import com.engineeringwithspringboot.showcase.uber.ride.support.Together;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Gap 1: nobody else is there, and a search ends all the same. */
class OverdueSearchesTest extends RideTest {

    @Autowired
    OverdueSearches overdue;

    @Test
    void itEndsWithinASecondOrSoOfItsMinute() {
        var ada = rider();
        var ride = ride(ada);
        db.sql("UPDATE rides SET match_by = this_moment() + interval '1 second' WHERE id = ?").param(ride).update();
        await().atMost(Duration.ofSeconds(5)).until(() -> status(ride).equals("NO_DRIVERS"));
        assertThat(count("SELECT extract(epoch FROM ended_at - match_by) * 1000 FROM rides WHERE id = ?", ride)).isBetween(0L, 2_500L);
        assertThat(api.get(ada, "/api/rides/" + ride).fact("minute-over")).isEqualTo("Closed by ride-service: the minute was over");
        ride(ada);
    }

    /** More than one round takes, by two at once. */
    @Test
    void many() {
        var ada = rider();
        fare(ada);
        db.sql("""
                WITH person AS (INSERT INTO people (id, name) SELECT 'many-' || n, 'Fan' FROM generate_series(1, 250) n RETURNING id),
                     fare AS (INSERT INTO fares (id, rider_id, pickup_lat, pickup_lng, dest_lat, dest_lng, metres, seconds, cents, expires_at, bought)
                              SELECT gen_random_uuid(), id, 1, 1, 1, 1, 1, 1, 200, this_moment(), true FROM person RETURNING id, rider_id)
                INSERT INTO rides (id, fare_id, rider_id, status, requested_at, match_by)
                SELECT gen_random_uuid(), id, rider_id, 'MATCHING', this_moment(), this_moment() FROM fare""").update();
        Together.run(2, i -> {
            overdue.sweep();
            return 0;
        });
        await().atMost(Duration.ofSeconds(5)).until(() -> count("SELECT count(*) FROM rides WHERE rider_id LIKE 'many-%' AND status = 'MATCHING'") == 0);
    }

    /** An acceptance has the ride's row when the minute is over: it stands, and the sweep doesn't wait for it. */
    @Test
    void anAcceptanceThatWasFirstStands() throws SQLException {
        var ride = ride(rider());
        var dee = driver();
        var offer = offered(ride, dee);
        endBothIn(1_000, ride, offer);
        try (var holder = Postgres.connect("rides"); var statement = holder.createStatement()) {
            holder.setAutoCommit(false);
            statement.execute("SELECT 1 FROM drivers WHERE driver_id = '" + dee + "' FOR UPDATE");
            var answer = Together.start(1, i -> answer(dee, offer, "ACCEPT"));               // has the ride, waits for the driver
            await().atMost(Duration.ofSeconds(1)).pollInterval(Duration.ofMillis(5)).until(() -> Postgres.waiting("rides") > 0);
            await().atMost(Duration.ofSeconds(2)).until(() -> count("SELECT count(*) FROM rides WHERE id = ? AND match_by <= this_moment()", ride) == 1);
            overdue.sweep();
            assertThat(answer.getFirst().isDone()).isFalse();
            assertThat(status(ride)).as("not closed over the head of the acceptance").isEqualTo("MATCHING");
            holder.commit();
            assertThat(Together.results(answer).getFirst().status()).isEqualTo(200);
        }
        overdue.sweep();
        assertThat(status(ride) + " " + row(dee)).isEqualTo("MATCHED - " + ride);
    }

    private void endBothIn(int millis, UUID ride, UUID offer) {
        db.sql("""
                WITH end_of AS (SELECT this_moment() + ? * interval '1 millisecond' AS at OFFSET 0),
                     a AS (UPDATE rides SET match_by = at FROM end_of WHERE id = ?),
                     b AS (UPDATE offers SET expires_at = at FROM end_of WHERE id = ?)
                UPDATE drivers SET offer_until = at FROM end_of WHERE offer_id = ?""").params(millis, ride, offer, offer).update();
    }

    /** At the end of the minute, to within a few ms: either the driver has the ride, or nobody has. */
    @Test
    void anAcceptanceMeetsTheSweep() {
        int accepted = 0;
        for (int i = 0; i < 30; i++) {
            var ride = ride(rider());
            var dee = driver();
            var offer = offered(ride, dee);
            endBothIn(i % 8, ride, offer);
            var answers = Together.run(3, n -> {
                if (n == 0) {
                    return answer(dee, offer, "ACCEPT");
                }
                for (int round = 0; round < 10; round++) {
                    overdue.sweep();
                }
                return null;
            });
            await().atMost(Duration.ofSeconds(3)).until(() -> !status(ride).equals("MATCHING"));
            var state = answers.getFirst().status() + " " + status(ride) + " " + row(dee);
            assertThat(state).isIn("200 MATCHED - " + ride, "409 NO_DRIVERS - -");
            accepted += answers.getFirst().status() == 200 ? 1 : 0;
        }
        System.out.println(accepted + " of 30 accepted in time");
    }
}
