package com.engineeringwithspringboot.showcase.strava.leaderboard.efforts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.leaderboard.support.BoardTest;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Postgres;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Redis;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Together;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Wire;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Two consumers at once, a crash between the boards and the commit, and a write that Redis gets to much later. */
@DirtiesContext
class RacesTest extends BoardTest {

    private static final long LATCH = 4711;
    private static final Redis REDIS = Redis.notStarted();
    private static Wire wire;
    private static String database;

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        REDIS.start();
        wire = new Wire(REDIS.port());
        database = own(registry, wire::port);
    }

    @AfterAll
    static void stop() throws IOException {
        wire.close();
        REDIS.stop();
    }

    @Autowired
    private Applying applying;

    @Override
    protected Redis redis() {
        return REDIS;
    }

    @Override
    protected String database() {
        return database;
    }

    @BeforeEach
    void whole() {
        awaitBuilt();
    }

    /** While a partition changes hands two consumers can be at the same athlete, with the same events or others. */
    @Test
    void twoConsumersAtTheSameAthlete() {
        for (int round = 0; round < 10; round++) {
            var ada = somebody("ada");
            var events = new ArrayList<Effort>();
            for (int i = 0; i < 5; i++) {
                var run = activity(ada, "GB", "RUN", i, 100);
                events.addAll(List.of(effort(run), effort(run.as("RIDE")), effort(i == 0 ? run.as("RIDE").deleted() : run)));
            }
            Together.run(events.size(), i -> {
                applying.apply(events.get(i));
                return null;
            });
            assertThat(metres("RIDE", "GB", ada)).isEqualTo(400);
            assertThat(metres("RUN", "GB", ada)).isZero();
        }
        boardsAreTrue("world", "GB");
    }

    /**
     * The commit is held at a latch (a trigger that runs when everything else is done), and then its connection is cut. The
     * boards were written already. The event comes again and still finds where the activity was before.
     */
    @Test
    void aCrashBetweenTheBoardsAndTheCommit() throws SQLException {
        var ada = somebody("ada");
        var run = send(activity(ada, "NO", "RUN", 0, 500));
        awaitApplied();
        Postgres.admin(database, "CREATE FUNCTION at_the_latch() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                        + "PERFORM pg_advisory_xact_lock(" + LATCH + "); RETURN NULL; END $$",
                "CREATE CONSTRAINT TRIGGER at_the_latch AFTER INSERT OR UPDATE ON efforts DEFERRABLE INITIALLY DEFERRED "
                        + "FOR EACH ROW EXECUTE FUNCTION at_the_latch()");
        try (var latch = Postgres.connect(database); var statement = latch.createStatement()) {
            statement.execute("SELECT pg_advisory_lock(" + LATCH + ")");
            send(run.as("RIDE"));
            await("at the commit").atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(20)).until(() -> waiting() > 0);
            assertThat(metres("RIDE", "NO", ada)).as("the boards come first").isEqualTo(500);
            assertThat(truth("RIDE", "NO", "all-time")).as("not committed").isEmpty();
            Postgres.admin(database, "SELECT pg_terminate_backend(pid) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted "
                    + "AND objid = " + LATCH);
        }
        awaitApplied();
        Postgres.admin(database, "DROP TRIGGER at_the_latch ON efforts", "DROP FUNCTION at_the_latch");
        assertThat(metres("RUN", "NO", ada)).isZero();
        assertThat(metres("RIDE", "NO", ada)).isEqualTo(500);
        boardsAreTrue("world", "NO");
    }

    /** The network keeps a write until its sender has given up, the event was applied again, and a newer one too. */
    @Test
    void aWriteThatArrivesLongAfterItsSenderGaveUp() {
        var ada = somebody("ada");
        wire.before("board:total:RUN:KE", wire::hold);
        send(activity(ada, "KE", "RUN", 0, 100));
        awaitApplied();
        assertThat(wire.happened()).as("the first try was held").isTrue();
        send(activity(ada, "KE", "RUN", 0, 900));
        awaitApplied();
        assertThat(metres("RUN", "KE", ada)).isEqualTo(1_000);

        long scripts = scripts();
        wire.deliver();
        await("what was held has arrived").atMost(Duration.ofSeconds(20)).until(() -> scripts() > scripts);
        assertThat(metres("RUN", "KE", ada)).as("the old write changes nothing any more").isEqualTo(1_000);
        boardsAreTrue("world", "KE");
    }

    private static long scripts() {
        return REDIS.commands().info("commandstats").lines().filter(line -> line.startsWith("cmdstat_eval:"))
                .mapToLong(line -> Long.parseLong(line.replaceAll("^\\w+:calls=(\\d+),.*", "$1"))).findFirst().orElse(0);
    }

    private static Effort effort(Activity a) {
        return new Effort(a.athlete(), a.id(), a.country(), a.type(), a.endedAt(), a.metres(), a.state().equals("COMPLETE"), a.version());
    }

    private int waiting() throws SQLException {
        try (var db = Postgres.connect(database); var statement = db.createStatement();
             var rows = statement.executeQuery("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted AND objid = " + LATCH)) {
            rows.next();
            return rows.getInt(1);
        }
    }
}
