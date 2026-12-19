package com.engineeringwithspringboot.strava.systemtests.ep07b;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.activity.archive.ArchiveJob;
import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.phone.recording.GpsPoint;
import com.engineeringwithspringboot.strava.systemtests.support.CrashAtStep;
import com.engineeringwithspringboot.strava.systemtests.support.Infra;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Episode 7b: the archive job moves June's routes to object storage in December, and it dies: after its first step,
 * in the next run after its second, and so on until a run gets through. After every crash each route must open as it
 * was recorded, and in the end June must have left Postgres.
 */
abstract class ArchiveContract extends SystemTest {

    private final CrashAtStep crash = new CrashAtStep();
    private final Map<UUID, List<GpsPoint>> routes = new LinkedHashMap<>();

    /** activity.archive */
    abstract String archive();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.shards(1).set(Service.ACTIVITY, "activity.archive", archive())
                .set(Service.ACTIVITY, "activity.storage.endpoint", Infra.storage())
                .bean(Service.ACTIVITY, crash);
    }

    @Test
    void noCrashLosesARoute() throws SQLException {
        api.athlete("ada", "ZA");
        for (int i = 0; i < 6; i++) {
            save(i, Instant.parse("2026-06-10T07:00:00Z").plusSeconds(86_400L * i));
        }
        save(6, Instant.parse("2026-11-10T07:00:00Z"));

        int crashes = 0;
        while (crashesAt(crashes + 1)) {
            crashes++;
            assertEveryRouteOpens("after crash " + crashes);
        }
        System.out.printf("%s: every route survived %d crashes, after %s%n", archive(), crashes, crash.steps());
        assertThat(crash.steps()).as("the steps it crashed after").contains("copied", "switched", "dropped");
        assertEveryRouteOpens("archived");
        assertThat(months()).as("months still in Postgres").contains("routes_2026_11").doesNotContain("routes_2026_06");

        // A phone that was in a drawer since June: its run goes into Postgres, and out again with the next job.
        save(7, Instant.parse("2026-06-20T07:00:00Z"));
        assertEveryRouteOpens("a late upload");
        crash.arm(Integer.MAX_VALUE);
        system.bean(Service.ACTIVITY, ArchiveJob.class).run();
        assertEveryRouteOpens("the late upload archived");
        assertThat(months()).as("months still in Postgres").contains("routes_2026_11").doesNotContain("routes_2026_06");
    }

    private void save(int seed, Instant at) {
        var run = Course.run(seed).points(120, EVERY_5_SECONDS, at);
        routes.put(api.save("ada", "RUN", run, run.getLast().at()), run);
    }

    private boolean crashesAt(int step) {
        crash.arm(step);
        try {
            system.bean(Service.ACTIVITY, ArchiveJob.class).run();
            return false;
        } catch (CrashAtStep.Crash e) {
            return true;
        }
    }

    private void assertEveryRouteOpens(String when) {
        routes.forEach((id, route) -> {
            assertThat(api.open("ada", "ada", id).status()).as("%s: opening %s", when, id).isEqualTo(200);
            assertThat(api.detail("ada", "ada", id).route()).as("%s: route of %s", when, id).isEqualTo(route);
        });
    }

    private List<String> months() throws SQLException {
        try (var connection = system.shard(0); var statement = connection.createStatement();
             var rs = statement.executeQuery("""
                     SELECT c.relname FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid
                     WHERE inhparent = 'routes'::regclass AND c.relkind = 'r' ORDER BY 1""")) {
            var names = new java.util.ArrayList<String>();
            while (rs.next()) {
                names.add(rs.getString(1));
            }
            return names;
        }
    }
}
