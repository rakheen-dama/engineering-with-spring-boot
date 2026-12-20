package com.engineeringwithspringboot.showcase.strava.activity.shards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.engineeringwithspringboot.showcase.strava.activity.ActivityProperties;
import com.engineeringwithspringboot.showcase.strava.activity.support.ActivityTest;
import com.engineeringwithspringboot.showcase.strava.activity.support.DatabaseErrors;
import com.engineeringwithspringboot.showcase.strava.activity.support.Deadline;
import com.engineeringwithspringboot.showcase.strava.activity.support.Postgres;
import com.engineeringwithspringboot.showcase.strava.activity.support.Wire;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;

class ShardsTest extends ActivityTest {

    /** The table of people in contracts/README.md, which the companions and QA go by. */
    @Test
    void peopleAreWhereTheContractSays() {
        Map.of("ada", 2, "ben", 3, "cleo", 1, "dunja", 0, "emil", 1, "farah", 1, "goran", 2, "hana", 0)
                .forEach((athlete, shard) -> assertThat(shards.all().indexOf(shards.of(athlete))).as(athlete).isEqualTo(shard));
        assertThat(shards.of("ada").fact().text()).isEqualTo("shard 3 of 4");
    }

    /** An even share is 25%. */
    @Test
    void athletesAreSharedOut() {
        var shares = IntStream.range(0, 2_000).mapToObj(i -> shards.of("athlete-" + i)).collect(Collectors.groupingBy(s -> s, Collectors.counting()));
        assertThat(shares.values()).hasSize(4).allSatisfy(n -> assertThat(n).isBetween(400L, 600L));
    }

    /** Many small steps, each within its own limit, must not add up to more than the request has. */
    @Test
    void aTransactionEndsWithTheRequestsTime() {
        var shard = shards.all().getFirst();
        var deadline = new Deadline(Duration.ofMillis(1_500));
        assertThatThrownBy(() -> Deadline.within(deadline, () -> shard.inTransaction(() -> {
            for (int i = 0; i < 40; i++) {
                shard.db().sql("SELECT pg_sleep(0.1)").query((row, n) -> 0).single();
            }
            return null;
        }))).satisfies(e -> assertThat(DatabaseErrors.tooSlow(e)).as("%s", e).isTrue());
        assertThatThrownBy(() -> Deadline.within(new Deadline(Duration.ofMillis(900)), () -> shard.db().sql("SELECT 1").query(Integer.class).single()))
                .as("not a second left to wait for a connection").satisfies(e -> assertThat(DatabaseErrors.tooSlow(e)).isTrue());
        assertThat(shard.db().sql("SELECT 1").query(Integer.class).single()).isEqualTo(1);
    }

    /** It takes connections and says nothing. The start ends, and whoever started us tries again; it doesn't hang. */
    @Test
    void aStartAgainstAFrozenPostgresEnds() throws IOException {
        try (var wire = new Wire(Postgres.host(), Postgres.port())) {
            wire.freeze();
            var database = new ActivityProperties.Database(List.of(Postgres.urls("activity", wire.port()).split(",")), "activity", Postgres.PASSWORD, 5);
            assertTimeoutPreemptively(Duration.ofSeconds(20), () -> assertThatThrownBy(() ->
                    new Shards(new ActivityProperties(database, 3, null, null, null), new SimpleMeterRegistry())).isInstanceOf(FlywayException.class));
        }
    }

    /** A connection that a request had goes back to the pool without the request's limits. */
    @Test
    void limitsDontOutliveTheirRequest() {
        var shard = shards.all().getFirst();
        Deadline.within(new Deadline(Duration.ofMillis(1_200)), () -> shard.inTransaction(() -> 0));
        for (int i = 0; i < 10; i++) {
            assertThat(shard.db().sql("SELECT current_setting('transaction_timeout') || ' ' || current_setting('lock_timeout')")
                    .query(String.class).single()).isEqualTo("0 3s");
        }
    }
}
