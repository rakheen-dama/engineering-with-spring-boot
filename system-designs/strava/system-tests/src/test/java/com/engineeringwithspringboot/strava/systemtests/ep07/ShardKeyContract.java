package com.engineeringwithspringboot.strava.systemtests.ep07;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * Episode 7: two hundred athletes save a run on the same morning, on four shards. Sharding is there to share the work,
 * so no shard may get more than 40% of it (an even share is 25%).
 */
abstract class ShardKeyContract extends SystemTest {

    /** activity.sharding */
    abstract String sharding();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.shards(4).set(Service.ACTIVITY, "activity.sharding", sharding());
    }

    @Test
    void aMorningsUploadsAreSharedOut() throws SQLException {
        for (int i = 0; i < 200; i++) {
            api.athlete("athlete-" + i, "ZA");
            var run = Course.run(i).points(3, EVERY_5_SECONDS, start().plus(Duration.ofSeconds(30L * i)));
            api.save("athlete-" + i, "RUN", run, run.getLast().at());
        }
        var perShard = new long[system.shards()];
        for (int i = 0; i < perShard.length; i++) {
            try (var connection = system.shard(i); var statement = connection.createStatement();
                 var rs = statement.executeQuery("SELECT count(*) FROM activities WHERE athlete_id LIKE 'athlete-%'")) {
                rs.next();
                perShard[i] = rs.getLong(1);
            }
        }
        System.out.printf("%s: activities per shard %s%n", sharding(), Arrays.toString(perShard));
        assertThat(Arrays.stream(perShard).sum()).isEqualTo(200);
        assertThat(Arrays.stream(perShard).max().orElseThrow()).as("activities on the busiest shard, of 200")
                .isLessThanOrEqualTo(80);
    }

    /** Whatever the key, the feed finds everything. */
    @Test
    void theFeedFindsThemAll() {
        api.athlete("ben", "ZA");
        for (int f = 0; f < 8; f++) {
            api.athlete("friend-" + f, "ZA");
            api.friends("ben", "friend-" + f);
            for (int day = 0; day < 3; day++) {
                var run = Course.run(f).points(3, EVERY_5_SECONDS, start().minus(Duration.ofDays(day)));
                api.save("friend-" + f, "RUN", run, run.getLast().at());
            }
        }
        assertThat(api.wholeFeed("ben", "FRIENDS")).hasSize(24)
                .isSortedAccordingTo(java.util.Comparator.comparing(
                        (com.engineeringwithspringboot.strava.systemtests.support.Api.FeedEntry a) -> a.endedAt())
                        .reversed());
    }
}
