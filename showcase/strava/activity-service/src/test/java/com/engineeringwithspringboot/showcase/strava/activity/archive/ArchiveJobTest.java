package com.engineeringwithspringboot.showcase.strava.activity.archive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.activity.routes.RouteTable;
import com.engineeringwithspringboot.showcase.strava.activity.support.ActivityTest;
import com.engineeringwithspringboot.showcase.strava.activity.support.Api;
import com.engineeringwithspringboot.showcase.strava.activity.support.Postgres;
import com.engineeringwithspringboot.showcase.strava.activity.support.Recording;
import com.engineeringwithspringboot.showcase.strava.activity.support.StorageDoor;
import com.engineeringwithspringboot.showcase.strava.activity.support.StorageServer;
import com.engineeringwithspringboot.showcase.strava.activity.support.Together;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Old routes move to object storage. Whatever the job dies of, at every step each route opens as it was recorded. It is stopped
 * between two steps from outside: storage refuses the next one, or somebody holds the lock that it needs.
 */
class ArchiveJobTest extends ActivityTest {

    private static final StorageDoor DOOR = StorageDoor.shared();

    @Autowired
    ArchiveJob job;

    /** What other tests left of old months, so that a job that dies does it at this test's routes. */
    @BeforeEach
    void nothingOldIsLeft() {
        job.run();
    }

    /** Noon on the tenth, some months ago. */
    private static Instant monthsAgo(int months) {
        return Instant.now().atZone(ZoneOffset.UTC).minusMonths(months).withDayOfMonth(10).truncatedTo(ChronoUnit.DAYS).plusHours(12).toInstant();
    }

    private static String partition(Instant at) {
        var month = RouteTable.monthOf(at);
        return "routes_%04d_%02d".formatted(month.getYear(), month.getMonthValue());
    }

    private boolean inPostgres(String athlete, Instant at) {
        return count(athlete, "SELECT count(to_regclass(?))", partition(at)) == 1;
    }

    private long marked(String athlete, String column) {
        return count(athlete, "SELECT count(*) FROM activities WHERE athlete_id = ? AND " + column, athlete);
    }

    private static boolean inStorage(String athlete, Recording recording) {
        return StorageServer.keys().contains(Recording.keys(athlete, recording).getFirst());
    }

    @Test
    void noCrashLosesARoute() throws SQLException {
        var ada = athlete();
        var old = monthsAgo(6);
        var runs = new ArrayList<Recording>();
        for (int i = 0; i < 5; i++) {
            runs.add(Recording.run(i, 120, old.plusSeconds(86_400L * i)));
            api.save(ada, runs.get(i));
        }
        var hot = Recording.run(6, 120, monthsAgo(3));
        api.save(ada, hot);

        DOOR.refusing("PUT", job::run);
        assertThat(marked(ada, "copied")).as("said that there may be a copy, then died").isEqualTo(1);
        assertThat(marked(ada, "archived")).isZero();
        runs.forEach(run -> assertOpens(ada, run));

        DOOR.refusing("GET", job::run);
        assertThat(runs.stream().filter(run -> inStorage(ada, run))).as("copied, then died").hasSize(1);
        assertThat(marked(ada, "archived")).isZero();
        runs.forEach(run -> assertOpens(ada, run));

        try (var reader = Postgres.open(database(ada))) {
            reader.setAutoCommit(false);
            try (var statement = reader.createStatement()) {
                statement.execute("LOCK TABLE routes IN ACCESS SHARE MODE");                          // so the month can't be dropped
                job.run();
            }
            assertThat(marked(ada, "archived")).as("switched, then died").isEqualTo(5);
            assertThat(inPostgres(ada, old)).isTrue();
            runs.forEach(run -> assertOpens(ada, run));
        }

        job.run();
        assertThat(inPostgres(ada, old)).as("the month is gone from Postgres").isFalse();
        assertThat(inPostgres(ada, hot.start())).isTrue();
        assertThat(inStorage(ada, hot)).isFalse();
        runs.forEach(run -> assertOpens(ada, run));
        assertOpens(ada, hot);
        assertThat(api.route(ada, ada, runs.getFirst().id()).fact("route-from-archive")).matches("route: .* from the archive");

        var late = Recording.run(7, 120, old.plusSeconds(60));                                        // a phone from a drawer
        api.save(ada, late);
        assertOpens(ada, late);
        job.run();
        assertThat(inPostgres(ada, old)).isFalse();
        assertOpens(ada, late);
        runs.forEach(run -> assertOpens(ada, run));
    }

    /** Two instances, with people reading and saving meanwhile. */
    @Test
    void twoAtOnceDoNoHarm() {
        var old = monthsAgo(7);
        var athletes = List.of(athlete(), athlete(), athlete(), athlete());
        var runs = new ArrayList<Recording>();
        for (int i = 0; i < 12; i++) {
            runs.add(Recording.run(20 + i, 60, old.plusSeconds(3_600L * i)));
            api.save(athletes.get(i % 4), runs.get(i));
        }
        var late = new ArrayList<Recording>();
        for (int i = 3; i < 6; i++) {
            late.add(Recording.run(40 + i, 60, old.plusSeconds(i)));
            api.points(athletes.get(i % 4), late.getLast(), 0, 60).ok();
        }
        Together.run(12, i -> {
            if (i < 3) {
                job.run();
            } else if (i < 6) {
                assertThat(api.complete(athletes.get(i % 4), late.get(i - 3)).status()).isIn(200, 503);
            } else {
                runs.forEach(run -> {
                    var athlete = athletes.get(runs.indexOf(run) % 4);
                    var route = api.route(athlete, athlete, run.id());
                    assertThat(route.status()).as("%s", route.body()).isIn(200, 503);
                    assertThat(route.status() == 503 || run.is(route.body().get("points"))).isTrue();
                });
            }
            return null;
        });
        for (int i = 3; i < 6; i++) {
            api.complete(athletes.get(i % 4), late.get(i - 3)).ok();                                  // again, as a phone does after a 503
            assertOpens(athletes.get(i % 4), late.get(i - 3));
        }
        job.run();
        athletes.forEach(athlete -> assertThat(inPostgres(athlete, old)).isFalse());
        for (int i = 0; i < 12; i++) {
            assertOpens(athletes.get(i % 4), runs.get(i));
        }
        for (int i = 3; i < 6; i++) {
            assertOpens(athletes.get(i % 4), late.get(i - 3));
        }
    }

    /**
     * The job has switched everything that was there and waits for the table, to drop the month. A save has written its route into
     * that month, and commits now.
     */
    @Test
    void aRunSavedWhileTheJobWaitsForTheTableKeepsItsRoute() throws Exception {
        var ada = athlete();
        var old = monthsAgo(10);
        api.save(ada, Recording.run(60, 60, old));
        var late = Recording.run(61, 60, old.plusSeconds(500));
        api.points(ada, late, 0, 60).ok();
        try (var other = Postgres.open(database(ada)); var look = Postgres.open(database(ada)); var statement = other.createStatement()) {
            other.setAutoCommit(false);
            statement.execute("SELECT pg_advisory_xact_lock(hashtextextended('outbox|fellmark.activities|" + ada + "', 0))");
            var save = Together.start(1, i -> api.complete(ada, late));
            awaitWaiting(look, 1);
            var running = Together.start(1, i -> {
                job.run();
                return null;
            });
            awaitWaiting(look, 2);
            other.rollback();
            Together.results(save).getFirst().ok();
            Together.results(running);
        }
        assertOpens(ada, late);
        job.run();
        assertThat(inPostgres(ada, old)).isFalse();
        assertOpens(ada, late);
    }

    private static void awaitWaiting(Connection connection, int transactions) {
        await().atMost(Duration.ofSeconds(3)).pollInterval(Duration.ofMillis(10)).until(() -> Postgres.waiting(connection) == transactions);
    }

    /** Another instance is at this shard: nothing is touched. And while this one is at it, another would find the shard taken. */
    @Test
    void oneInstanceAtATime() throws Exception {
        var ada = athlete();
        var run = Recording.run(62, 60, monthsAgo(11));
        api.save(ada, run);
        try (var other = Postgres.open(database(ada)); var statement = other.createStatement()) {
            statement.execute("SELECT pg_advisory_lock(hashtextextended('route-archive', 0))");
            job.run();
            assertThat(marked(ada, "(copied OR archived)")).as("somebody else is at it").isZero();
            assertThat(inStorage(ada, run)).isFalse();
            statement.execute("SELECT pg_advisory_unlock(hashtextextended('route-archive', 0))");

            DOOR.hold("PUT");
            var running = Together.start(1, i -> {
                job.run();
                return null;
            });
            try {
                assertThat(DOOR.somebodyWaits()).isTrue();
                assertThat(taken(statement)).as("while it copies").isTrue();
            } finally {
                DOOR.letGo();
            }
            Together.results(running);
            assertThat(taken(statement)).as("afterwards").isFalse();
        }
        job.run();
        assertThat(inPostgres(ada, run.start())).isFalse();
        assertOpens(ada, run);
    }

    /** Whether somebody has the shard. Asks for it, and gives it back. */
    private static boolean taken(Statement statement) throws SQLException {
        try (var rows = statement.executeQuery("""
                SELECT CASE WHEN pg_try_advisory_lock(hashtextextended('route-archive', 0))
                            THEN NOT pg_advisory_unlock(hashtextextended('route-archive', 0)) ELSE true END""")) {
            rows.next();
            return rows.getBoolean(1);
        }
    }

    /** Storage has something else than it was given: the copy isn't taken, and Postgres keeps the route until there is a good one. */
    @Test
    void aDamagedCopyIsNotTaken() throws Exception {
        var ada = athlete();
        var run = Recording.run(63, 60, monthsAgo(4));
        api.save(ada, run);
        DOOR.hold("GET");
        var running = Together.start(1, i -> {
            job.run();
            return null;
        });
        try {
            assertThat(DOOR.somebodyWaits()).as("written, and about to be read back").isTrue();
            StorageServer.damage(Recording.keys(ada, run).getFirst());
        } finally {
            DOOR.letGo();
        }
        Together.results(running);
        assertThat(inPostgres(ada, run.start())).isTrue();
        assertThat(marked(ada, "archived")).isZero();
        assertOpens(ada, run);

        job.run();
        assertThat(inPostgres(ada, run.start())).isFalse();
        assertOpens(ada, run);
    }

    /** Copied but never switched to, then deleted by its athlete: the copy goes too. */
    @Test
    void aCopyThatWasNeverSwitchedToIsDeletedToo() {
        var ada = athlete();
        var run = Recording.run(50, 60, monthsAgo(8));
        api.save(ada, run);
        DOOR.refusing("GET", job::run);
        assertThat(inStorage(ada, run)).isTrue();
        api.delete(ada, Api.path(ada, run.id())).ok();
        assertThat(inStorage(ada, run)).isFalse();
        job.run();
        assertThat(marked(ada, "copied")).isZero();
    }

    /** Deleted while the copy is on its way to storage: the job finds out, and takes it away again. */
    @Test
    void deletedWhileItIsCopied() throws Exception {
        var ada = athlete();
        var run = Recording.run(51, 60, monthsAgo(9));
        api.save(ada, run);
        DOOR.hold("PUT");
        var running = Together.start(1, i -> {
            job.run();
            return null;
        });
        try {
            assertThat(DOOR.somebodyWaits()).isTrue();
            api.delete(ada, Api.path(ada, run.id())).ok();
        } finally {
            DOOR.letGo();
        }
        Together.results(running);
        job.run();
        assertThat(inStorage(ada, run)).isFalse();
        assertThat(marked(ada, "archived")).isZero();
    }

    /** J7: with storage gone, figures and outline are there, the route is a 503 in time, deleting works, and new ones save. */
    @Test
    void withoutStorage() {
        var ada = athlete();
        var run = Recording.run(52, 200, monthsAgo(5));
        var other = Recording.run(53, 200, monthsAgo(5).plusSeconds(3_600));
        api.save(ada, run);
        api.save(ada, other);
        job.run();
        StorageServer.whileGone(() -> {
            assertThat(api.activity(ada, ada, run.id()).ok().body().at("/outline/lat")).hasSize(64);
            assertThat(inTime(() -> api.route(ada, ada, run.id()))).satisfies(a -> a.isProblem(503, "storage-unavailable"));
            assertThat(inTime(() -> api.delete(ada, Api.path(ada, other.id()))).status()).isEqualTo(204);
            api.save(ada, Recording.run(54, 20, hoursAgo(3)));
            job.run();
        });
        StorageServer.whilePaused(() ->
                assertThat(inTime(() -> api.route(ada, ada, run.id()))).satisfies(a -> a.isProblem(503, "storage-unavailable")));
        assertOpens(ada, run);
        job.run();
        assertThat(inStorage(ada, other)).as("the deleted one's copy, once storage is back").isFalse();
        assertThat(inStorage(ada, run)).isTrue();
    }

    /** The gateway gives up after 5 s. */
    private static Api.Reply inTime(Supplier<Api.Reply> request) {
        long began = System.nanoTime();
        var reply = request.get();
        assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(5));
        return reply;
    }
}
