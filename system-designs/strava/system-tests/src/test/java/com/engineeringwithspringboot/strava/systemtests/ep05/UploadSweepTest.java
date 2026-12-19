package com.engineeringwithspringboot.strava.systemtests.ep05;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.activity.domain.UploadSweep;
import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.phone.sync.ReplyHook;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/** Uploads that stop halfway: kept for a month, then forgotten, and the phone can still come back after that. */
class UploadSweepTest extends SystemTest {

    private final AtomicInteger replies = new AtomicInteger();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        ReplyHook offlineAfterTwoChunks = (method, path) -> {
            if (replies.incrementAndGet() == 2) {
                phone("ada").online(false);
            }
        };
        system.set(Service.PHONE, "phone.chunk-points", 100).bean(Service.PHONE, offlineAfterTwoChunks);
    }

    @Test
    void aPhoneThatComesBackAfterTheSweepStartsAgain() throws SQLException {
        api.athlete("ada", "ZA");
        var run = Course.run(1).points(361, EVERY_5_SECONDS, start());
        var phone = phone("ada");
        phone.start("RUN", false, start());
        run.forEach(phone::gps);
        phone.stop(run.getLast().at());
        assertThat(phone.sync()).as("saved, with the network gone after two chunks").isFalse();
        assertThat(chunks("ada")).isEqualTo(2);

        clock.advance(Duration.ofDays(29));
        sweep();
        assertThat(chunks("ada")).as("after 29 days").isEqualTo(2);
        clock.advance(Duration.ofDays(2));
        sweep();
        assertThat(chunks("ada")).as("after 31 days").isZero();

        phone.online(true);
        assertThat(phone.sync()).as("saved").isTrue();
        var saved = api.feed("ada", "USER", null, 1).activities().getFirst();
        assertThat(api.detail("ada", "ada", saved.activityId()).route()).as("the whole run").isEqualTo(run);
        assertThat(chunks("ada")).as("chunks left over").isZero();
        sweep();
        assertThat(api.feed("ada", "USER", null, 1).activities()).as("a saved run is no upload").hasSize(1);
    }

    /** The source's API: the server records, so it must tell a long ride from one that nobody ever stopped. */
    @Test
    void aRecordingThatWasNeverStoppedIsForgotten() throws SQLException {
        api.athlete("bea", "ZA");
        var now = clock.instant();
        var points = Course.run(2).points(10, EVERY_5_SECONDS, now);
        var id = api.call(HttpMethod.POST, "bea", "/v1/athletes/bea/activities", Map.of("type", "RUN", "at", now)).ok()
                .get("activityId").asString();
        var activity = "/v1/athletes/bea/activities/" + id;
        api.call(HttpMethod.POST, "bea", activity + "/points", points.subList(0, 5)).ok();
        clock.advance(Duration.ofDays(20));
        api.call(HttpMethod.POST, "bea", activity + "/points", points.subList(5, 10)).ok();
        clock.advance(Duration.ofDays(20));
        sweep();
        assertThat(api.call(HttpMethod.GET, "bea", activity, null).ok().get("points").asInt())
                .as("40 days old, its last points 20").isEqualTo(10);

        clock.advance(Duration.ofDays(11));
        sweep();
        assertThat(api.call(HttpMethod.GET, "bea", activity, null).status()).isEqualTo(404);
        assertThat(chunks("bea")).isZero();
    }

    /** Started on a phone whose owner is only now back in reach: old by its own clock, new to the server. */
    @Test
    void aRecordingThatJustArrivedIsNotOldHoweverLongAgoItStarted() {
        api.athlete("cal", "ZA");
        var at = clock.instant().minus(Duration.ofDays(60));
        var points = Course.run(3).points(5, EVERY_5_SECONDS, at);
        var id = api.call(HttpMethod.POST, "cal", "/v1/athletes/cal/activities", Map.of("type", "RUN", "at", at)).ok()
                .get("activityId").asString();
        sweep();
        assertThat(api.call(HttpMethod.POST, "cal", "/v1/athletes/cal/activities/" + id + "/points", points).status())
                .as("its first points").isEqualTo(204);
    }

    private void sweep() {
        system.bean(Service.ACTIVITY, UploadSweep.class).run();
    }

    private long chunks(String athlete) throws SQLException {
        long chunks = 0;
        for (int i = 0; i < system.shards(); i++) {
            try (var connection = system.shard(i);
                 var statement = connection.prepareStatement("SELECT count(*) FROM upload_chunks WHERE athlete_id = ?")) {
                statement.setString(1, athlete);
                try (var rs = statement.executeQuery()) {
                    rs.next();
                    chunks += rs.getLong(1);
                }
            }
        }
        return chunks;
    }
}
