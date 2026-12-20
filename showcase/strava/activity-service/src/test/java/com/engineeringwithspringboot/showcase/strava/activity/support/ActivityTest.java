package com.engineeringwithspringboot.showcase.strava.activity.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.strava.activity.shards.Shard;
import com.engineeringwithspringboot.showcase.strava.activity.shards.Shards;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The service as it runs, against real Postgres (its four databases, as its own user), Kafka and storage. Tests share it and
 * use athletes of their own. The nightly jobs run when a test runs them.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=activity-service", "management.server.port=0", "management.tracing.export.enabled=false", "LOG_FORMAT=",
        "ACTIVITY_DB_PASSWORD=" + Postgres.PASSWORD, "ACTIVITY_STORAGE_SECRET=" + StorageServer.SECRET,
        "GATEWAY_TO_ACTIVITY_TOKEN=" + Api.GATEWAY, "ARCHIVE_CRON=-", "activity.sweep-cron=-"})
@Import(ActivityTest.Clock.class)
public abstract class ActivityTest {

    @TestConfiguration
    public static class Clock {

        @Bean
        @Primary
        InstantSource testClock() {
            return new TestClock();
        }
    }

    private static final AtomicInteger NAMES = new AtomicInteger();

    @DynamicPropertySource
    static void surroundings(DynamicPropertyRegistry registry) {
        registry.add("ACTIVITY_DB_URLS", () -> Postgres.urls("activity"));
        registry.add("KAFKA_BOOTSTRAP_SERVERS", () -> Kafka.shared().address());
        registry.add("STORAGE_URL", () -> StorageDoor.shared().url());
    }

    @LocalServerPort
    protected int port;
    @Autowired
    protected Shards shards;
    @Autowired
    protected InstantSource serverClock;
    protected TestClock clock;
    protected Api api;

    @BeforeEach
    void connect() {
        api = new Api(port);
        clock = (TestClock) serverClock;
    }

    @AfterEach
    void realTime() {
        clock.real();
    }

    /** Somebody new, whom the service knows. */
    protected String athlete() {
        return athlete("GB");
    }

    protected String athlete(String country) {
        var id = "athlete-" + NAMES.incrementAndGet();
        api.introduce(id, country);
        return id;
    }

    /** Somebody new on the same shard as another, or on another one. */
    protected String athlete(String than, boolean sameShard) {
        while (true) {
            var id = "athlete-" + NAMES.incrementAndGet();
            if ((shards.of(id) == shards.of(than)) == sameShard) {
                api.introduce(id, "GB");
                return id;
            }
        }
    }

    protected static Instant hoursAgo(int hours) {
        return Instant.now().minus(Duration.ofHours(hours)).truncatedTo(ChronoUnit.SECONDS);
    }

    protected Shard shard(String athlete) {
        return shards.of(athlete);
    }

    /** The database of an athlete's shard, for a connection of the test's own. */
    protected String database(String athlete) {
        return "activity_" + shards.all().indexOf(shard(athlete));
    }

    protected long count(String athlete, String sql, Object... parameters) {
        return shard(athlete).db().sql(sql).params(parameters).query(Long.class).single();
    }

    protected long chunks(String athlete) {
        return count(athlete, "SELECT count(*) FROM upload_chunks WHERE athlete_id = ?", athlete);
    }

    protected long activities(String athlete) {
        return count(athlete, "SELECT count(*) FROM activities WHERE athlete_id = ?", athlete);
    }

    protected void assertOpens(String athlete, Recording recording) {
        var route = api.route(athlete, athlete, recording.id()).ok();
        assertThat(recording.is(route.body().required("points"))).as("the route of %s is as it was recorded", recording.id()).isTrue();
    }
}
