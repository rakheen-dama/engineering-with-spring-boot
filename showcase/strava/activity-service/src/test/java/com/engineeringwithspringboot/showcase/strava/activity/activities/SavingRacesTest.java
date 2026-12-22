package com.engineeringwithspringboot.showcase.strava.activity.activities;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.activity.routes.RouteTable;
import com.engineeringwithspringboot.showcase.strava.activity.support.ActivityTest;
import com.engineeringwithspringboot.showcase.strava.activity.support.Api;
import com.engineeringwithspringboot.showcase.strava.activity.support.Postgres;
import com.engineeringwithspringboot.showcase.strava.activity.support.Recording;
import com.engineeringwithspringboot.showcase.strava.activity.support.Together;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Everything at once about one activity. The database says who was right. */
class SavingRacesTest extends ActivityTest {

    @Autowired
    UploadSweep sweep;

    /** Two phones' worth of tries: all get 200, and it is saved once. */
    @RepeatedTest(3)
    void completedManyTimesAtOnceItIsSavedOnce() {
        var ada = athlete();
        var run = Recording.run(1, 1_000, hoursAgo(4));
        api.points(ada, run, 0, 1_000).ok();
        var answers = Together.run(8, i -> api.complete(ada, run));
        assertThat(answers).allSatisfy(a -> assertThat(a.status()).isIn(200, 503));
        assertThat(answers.stream().filter(a -> a.status() == 200 && a.fact("saved") != null)).hasSize(1);
        assertThat(answers.stream().filter(a -> a.status() == 200).map(a -> a.number("version"))).containsOnly(1L);
        assertThat(activities(ada)).isEqualTo(1);
        assertThat(chunks(ada)).isZero();
    }

    /** A late repetition of a chunk must not slip in behind the save and stay there. */
    @RepeatedTest(5)
    void chunksThatCrossTheSaveLeaveNothingBehind() {
        var ada = athlete();
        var run = Recording.run(2, 400, hoursAgo(4));
        for (int first = 0; first < 400; first += 100) {
            api.points(ada, run, first, 100).ok();
        }
        Together.run(9, i -> i == 4 ? api.complete(ada, run) : api.points(ada, run, 100 * (i % 4), 100));
        api.complete(ada, run).ok();
        assertThat(chunks(ada)).isZero();
        assertOpens(ada, run);
    }

    /** The chunk has looked and found nothing saved; now the save comes. It must wait, or the chunk is stored behind it for good. */
    @Test
    void aSaveWaitsForTheChunkThatIsBeingStored() throws Exception {
        var ada = athlete();
        var run = Recording.run(3, 10, hoursAgo(4));
        api.points(ada, run, 0, 10).ok();
        try (var other = Postgres.open(database(ada))) {
            other.setAutoCommit(false);
            execute(other, "INSERT INTO upload_chunks SELECT athlete_id, activity_id, 5, points, data, received_at"
                    + " FROM upload_chunks WHERE athlete_id = '" + ada + "'");
            var chunk = Together.start(1, i -> api.points(ada, run, 5, 5));              // waits for what becomes of the same row
            awaitWaiting(other, 1);
            var save = Together.start(1, i -> api.complete(ada, run));
            await().atMost(Duration.ofSeconds(2)).until(() -> save.getFirst().isDone() || Postgres.waiting(other) == 2);
            other.rollback();
            Together.results(chunk).getFirst().ok();
            Together.results(save).getFirst().ok();
        }
        assertThat(chunks(ada)).as("left behind").isZero();
        assertOpens(ada, run);
    }

    @RepeatedTest(5)
    void savedAndDeletedAndCorrectedAtOnce() {
        var ada = athlete();
        var run = Recording.run(4, 100, hoursAgo(4));
        api.save(ada, run);
        var path = Api.path(ada, run.id());
        var answers = Together.run(9, i -> switch (i % 3) {
            case 0 -> api.complete(ada, run);
            case 1 -> api.patch(ada, path, "{\"type\":\"" + (i == 1 ? "RIDE" : "RUN") + "\"}");
            default -> api.delete(ada, path);
        });
        assertThat(answers).allSatisfy(a -> assertThat(a.status()).isIn(200, 204, 404));
        assertThat(count(ada, "SELECT count(*) FROM activities WHERE athlete_id = ? AND state = 'DELETED'", ada)).isEqualTo(1);
        assertThat(count(ada, "SELECT count(*) FROM routes WHERE athlete_id = ?", ada)).isZero();
        assertThat(api.complete(ada, run).ok().text("state")).isEqualTo("DELETED");
    }

    @Test
    void thirtyDaysWithoutAnyoneGoingOn() {
        var ada = athlete();
        var run = Recording.run(5, 300, hoursAgo(4));
        api.points(ada, run, 0, 100).ok();
        api.points(ada, run, 100, 100).ok();
        clock.advance(Duration.ofDays(29));
        sweep.run();
        assertThat(chunks(ada)).isEqualTo(2);
        api.points(ada, run, 0, 100).ok();                                       // nothing new, but somebody is at it
        clock.advance(Duration.ofDays(2));
        sweep.run();
        assertThat(chunks(ada)).as("31 days after the first chunks, 2 after the last").isEqualTo(2);
        clock.advance(Duration.ofDays(29));
        sweep.run();
        assertThat(chunks(ada)).isZero();

        assertThat(api.complete(ada, run).number("missingFrom")).isZero();
        api.save(ada, run);
        clock.advance(Duration.ofDays(60));
        sweep.run();
        clock.real();
        assertOpens(ada, run);
    }

    /** The sweep has made its list; then the phone comes back. */
    @Test
    void aPhoneThatComesBackDuringTheSweepKeepsItsPoints() throws Exception {
        var ada = athlete();
        var run = Recording.run(6, 200, hoursAgo(4));
        api.points(ada, run, 0, 100).ok();
        clock.advance(Duration.ofDays(31));
        try (var phone = Postgres.open(database(ada))) {
            phone.setAutoCommit(false);
            execute(phone, "SELECT pg_advisory_xact_lock(hashtextextended('activity|" + ada + "|" + run.id() + "', 0))");
            var sweeping = Together.start(1, i -> {
                sweep.run();
                return null;
            });
            awaitWaiting(phone, 1);
            execute(phone, "INSERT INTO upload_chunks SELECT athlete_id, activity_id, 100, points, data, now() + interval '31 days'"
                    + " FROM upload_chunks WHERE athlete_id = '" + ada + "'");
            phone.commit();
            Together.results(sweeping);
        }
        assertThat(chunks(ada)).isEqualTo(2);
    }

    /**
     * The caller is looked up slowly, then somebody holds the activity. The request's time is one limit for both: were it to
     * begin anew in between, the answer would come when the gateway has given up.
     */
    @Test
    void slowTwiceIsStillInTime() throws Exception {
        var ada = athlete();
        var run = Recording.run(9, 30, hoursAgo(3));
        api.save(ada, run);
        try (var people = Postgres.open(database(ada)); var activity = Postgres.open(database(ada))) {
            people.setAutoCommit(false);
            activity.setAutoCommit(false);
            execute(people, "LOCK TABLE athletes IN ACCESS EXCLUSIVE MODE");
            execute(activity, "SELECT pg_advisory_xact_lock(hashtextextended('activity|" + ada + "|" + run.id() + "', 0))");
            long began = System.nanoTime();
            var answer = Together.start(1, i -> {
                var reply = api.patch(ada, Api.path(ada, run.id()), "{\"type\":\"RIDE\"}");
                assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(5));
                return reply;
            });
            Thread.sleep(2_700);                                                          // that slow
            people.rollback();
            Together.results(answer).getFirst().isProblem(503, "busy");
        }
    }

    /** A run of an old month is being saved at the moment the archive drops that month. */
    @Test
    void aSaveThatLosesItsPartitionMakesItAgain() throws Exception {
        var ada = athlete();
        var old = Instant.now().minus(Duration.ofDays(300));
        var month = RouteTable.monthOf(old);
        var first = Recording.run(7, 12, old);
        api.save(ada, first);
        var late = Recording.run(8, 12, old.plusSeconds(1));
        api.points(ada, late, 0, 12).ok();
        try (var job = Postgres.open(database(ada))) {
            job.setAutoCommit(false);
            execute(job, "LOCK TABLE routes IN ACCESS EXCLUSIVE MODE");
            execute(job, "DROP TABLE routes_%04d_%02d".formatted(month.getYear(), month.getMonthValue()));
            execute(job, "DELETE FROM activities WHERE athlete_id = '" + ada + "'");
            var save = Together.start(1, i -> api.complete(ada, late));
            awaitWaiting(job, 1);
            job.commit();
            Together.results(save).getFirst().ok();
        }
        assertOpens(ada, late);
    }

    /** The first runs of a month, all at once. */
    @Test
    void aMonthsFirstRoutesComeTogether() {
        var start = Instant.now().minus(Duration.ofDays(340));
        var athletes = List.of(athlete(), athlete(), athlete(), athlete(), athlete(), athlete());
        var runs = athletes.stream().map(a -> Recording.run(a.hashCode(), 5, start)).toList();
        Together.run(6, i -> api.save(athletes.get(i), runs.get(i)));
        for (int i = 0; i < 6; i++) {
            assertOpens(athletes.get(i), runs.get(i));
        }
    }

    static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    static void awaitWaiting(Connection connection, int transactions) {
        await().atMost(Duration.ofSeconds(3)).pollInterval(Duration.ofMillis(20)).until(() -> Postgres.waiting(connection) == transactions);
    }
}
