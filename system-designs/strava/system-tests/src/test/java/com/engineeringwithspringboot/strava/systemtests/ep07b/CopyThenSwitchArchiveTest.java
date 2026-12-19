package com.engineeringwithspringboot.strava.systemtests.ep07b;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.strava.activity.archive.ArchiveJob;
import com.engineeringwithspringboot.strava.activity.archive.ArchiveStorage;
import com.engineeringwithspringboot.strava.activity.domain.Activity;
import com.engineeringwithspringboot.strava.activity.domain.ActivityType;
import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

/**
 * Copy, check, switch the activity to the copy, and only then drop the old month: at every step there is a whole
 * route.
 */
class CopyThenSwitchArchiveTest extends ArchiveContract {

    @Override
    String archive() {
        return "copy-then-switch";
    }

    /** A run of an old month is being saved at the moment the job drops that month's partition. */
    @Test
    void aSaveThatLosesItsPartitionMakesItAgain() throws Exception {
        api.athlete("bea", "ZA");
        var at = Instant.parse("2026-04-10T07:00:00Z");
        var first = Course.run(20).points(12, EVERY_5_SECONDS, at);
        api.delete("bea", api.save("bea", "RUN", first, first.getLast().at()));      // April exists, and is empty
        var late = Course.run(21).points(12, EVERY_5_SECONDS, at.plus(Duration.ofDays(1)));

        try (var job = system.shard(0)) {
            job.setAutoCommit(false);
            execute(job, "LOCK TABLE routes IN ACCESS EXCLUSIVE MODE");
            execute(job, "DROP TABLE routes_2026_04");
            var save = CompletableFuture.supplyAsync(() -> api.save("bea", "RUN", late, late.getLast().at()));
            await("the save waits for the job").atMost(Duration.ofSeconds(4)).until(this::somebodyWaitsForRoutes);
            job.commit();
            assertThat(api.detail("bea", "bea", save.join()).route()).isEqualTo(late);
        }
    }

    /** The athlete deleted the activity while object storage was away: gone for everybody, and from storage later. */
    @Test
    void aDeletedRouteLeavesStorageWithTheNextJob() throws SQLException {
        api.athlete("cal", "ZA");
        var at = Instant.parse("2026-03-10T07:00:00Z");
        var run = Course.run(22).points(12, EVERY_5_SECONDS, at);
        var id = api.save("cal", "RUN", run, run.getLast().at());
        var job = system.bean(Service.ACTIVITY, ArchiveJob.class);
        var storage = system.bean(Service.ACTIVITY, ArchiveStorage.class);
        var archived = new Activity(id, "cal", ActivityType.RUN, Activity.State.COMPLETE, List.of(), at, null, 0, 0, 0,
                12, true, 1);
        job.run();
        assertThat(storage.read(archived)).as("in storage").hasSize(12);

        try (var connection = system.shard(0)) {      // what a delete leaves behind when storage doesn't answer
            execute(connection, "UPDATE activities SET state = 'DELETED', copied = true WHERE id = '" + id + "'");
        }
        job.run();
        assertThatThrownBy(() -> storage.read(archived)).isInstanceOf(NoSuchKeyException.class);
    }

    /** The job dies between copying a route and switching to the copy; then the athlete deletes the activity. */
    @Test
    void aCopyThatWasNeverSwitchedToIsDeletedToo() {
        api.athlete("dan", "ZA");
        var at = Instant.parse("2026-02-10T07:00:00Z");
        var run = Course.run(23).points(12, EVERY_5_SECONDS, at);
        var id = api.save("dan", "RUN", run, run.getLast().at());
        assertThat(crashesAt(1)).as("crashed right after the copy").isTrue();
        var storage = system.bean(Service.ACTIVITY, ArchiveStorage.class);
        var copy = new Activity(id, "dan", ActivityType.RUN, Activity.State.COMPLETE, List.of(), at, null, 0, 0, 0, 12,
                true, 1);
        assertThat(storage.read(copy)).as("the copy").hasSize(12);

        api.delete("dan", id);
        assertThatThrownBy(() -> storage.read(copy)).isInstanceOf(NoSuchKeyException.class);
    }

    private boolean somebodyWaitsForRoutes() throws SQLException {
        try (var connection = system.shard(0); var statement = connection.createStatement();
             var rs = statement.executeQuery("""
                     SELECT count(*) FROM pg_locks WHERE relation = 'routes'::regclass AND NOT granted""")) {
            rs.next();
            return rs.getLong(1) > 0;
        }
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
