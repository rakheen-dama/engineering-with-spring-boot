package com.engineeringwithspringboot.strava.systemtests.measure;

import com.engineeringwithspringboot.strava.activity.domain.ActivityIds;
import com.engineeringwithspringboot.strava.leaderboard.effort.ActivityEvent;
import com.engineeringwithspringboot.strava.leaderboard.effort.ActivityEvents;
import com.engineeringwithspringboot.strava.leaderboard.read.QueryTotals;
import com.engineeringwithspringboot.strava.leaderboard.read.Totals;
import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.phone.Phones;
import com.engineeringwithspringboot.strava.phone.live.LiveChannel;
import com.engineeringwithspringboot.strava.phone.viewer.BufferedPlayback;
import com.engineeringwithspringboot.strava.systemtests.support.Api;
import com.engineeringwithspringboot.strava.systemtests.support.Following;
import com.engineeringwithspringboot.strava.systemtests.support.Redis;
import com.engineeringwithspringboot.strava.systemtests.support.RouteBytes;
import com.engineeringwithspringboot.strava.systemtests.support.RowsRead;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.strava.systemtests.support.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The README's sweeps that don't need k6: counts and simulated times, so they come out the same on any machine (the
 * shards' shares and the packed bytes to a few percent: ids are random). {@code ./gradlew
 * :system-designs:strava:system-tests:measure}.
 */
@Tag("measurement")
class SweepsTest {

    private static final Instant START = Instant.parse("2026-12-08T07:00:00Z");
    private static final Duration FIVE_SECONDS = Duration.ofSeconds(5);

    private static SystemUnderTest.Builder system() {
        var clock = new TestClock(START);
        LiveChannel inline = Runnable::run;
        return SystemUnderTest.builder().bean(Service.ACTIVITY, clock).bean(Service.LEADERBOARD, clock)
                .bean(Service.PHONE, inline);
    }

    /** Episode 4: an hour's run, with a share of it out of reach. */
    @Test
    void deadZones() throws Exception {
        var table = new Table("Out of reach", "Recording", "Points recorded", "Points lost", "Requests");
        for (var mode : new String[][] {{"online", "append"}, {"journal", "idempotent"}}) {
            try (var system = system().set(Service.PHONE, "phone.recording", mode[0])
                    .set(Service.PHONE, "phone.sync", mode[1]).start()) {
                var api = new Api(system.uri(Service.GATEWAY));
                for (int percent : new int[] {0, 10, 50, 90}) {
                    var athlete = "athlete-" + percent;
                    api.athlete(athlete, "ZA");
                    var run = Course.run(percent).points(721, FIVE_SECONDS, START);
                    var phone = system.bean(Service.PHONE, Phones.class).of(athlete);
                    phone.start("RUN", false, START);
                    int gone = 720 * percent / 100;
                    run.subList(0, 360 - gone / 2).forEach(phone::gps);
                    phone.online(false);
                    run.subList(360 - gone / 2, 360 + gone / 2).forEach(phone::gps);
                    phone.online(true);
                    run.subList(360 + gone / 2, 721).forEach(phone::gps);
                    phone.stop(run.getLast().at());
                    phone.sync();
                    var saved = api.feed(athlete, "USER", null, 1).activities().getFirst();
                    int points = api.detail(athlete, athlete, saved.activityId()).route().size();
                    table.row(percent + "%", mode[0], run.size(), run.size() - points, phone.requests());
                }
            }
        }
        table.write("dead-zones");
    }

    /** Episode 4: how often the journal is written, against what a dead battery costs. */
    @Test
    void journalIntervals() throws Exception {
        var table = new Table("Journal written every", "Writes in an hour", "Lost at 50 random moments: mean", "most");
        for (int interval : new int[] {5, 10, 30, 60}) {
            try (var system = system().set(Service.PHONE, "phone.journal-interval", interval + "s").start()) {
                var random = new Random(1);
                long total = 0;
                long most = 0;
                for (int i = 0; i < 50; i++) {
                    // A ride: a point every 2 s, finer than any of the intervals.
                    var ride = Course.ride(i).points(600, Duration.ofSeconds(2), START);
                    int dies = 60 + random.nextInt(500);
                    var phone = system.bean(Service.PHONE, Phones.class).of("rider-" + i);
                    phone.start("RIDE", false, START);
                    ride.subList(0, dies).forEach(phone::gps);
                    phone.die();
                    phone.reopen();
                    long lost = 2L * (dies - phone.current().orElseThrow().points().size());
                    total += lost;
                    most = Math.max(most, lost);
                }
                table.row(interval + " s", 3600 / interval, "%.1f s".formatted(total / 50.0), most + " s");
            }
        }
        table.write("journal-intervals");
    }

    /** Episode 6. */
    @Test
    void bytesPerPoint() throws Exception {
        var table = new Table("Points per route", "GPS error", "rows: bytes per point", "packed: bytes per point");
        for (int points : new int[] {300, 600, 3000}) {
            for (int error : new int[] {2, 5}) {
                var perPoint = new double[2];
                for (int layout = 0; layout < 2; layout++) {
                    try (var system = system().shards(1)
                            .set(Service.ACTIVITY, "activity.routes", layout == 0 ? "rows" : "packed").start()) {
                        var api = new Api(system.uri(Service.GATEWAY));
                        api.athlete("ada", "ZA");
                        int routes = 60_000 / points;
                        for (int i = 0; i < routes; i++) {
                            var run = new Course(-33.918861, 18.4233, 3, error, i)
                                    .points(points, FIVE_SECONDS, START.plusSeconds(60L * i));
                            api.save("ada", "RUN", run, run.getLast().at());
                        }
                        perPoint[layout] = (double) RouteBytes.stored(system) / ((long) routes * points);
                    }
                }
                table.row(points, error + " m", "%.0f".formatted(perPoint[0]), "%.1f".formatted(perPoint[1]));
            }
        }
        table.write("bytes-per-point");
    }

    /** Episode 7. */
    @Test
    void shardShares() throws Exception {
        var table = new Table("Shards", "Key", "Uploads of one day per shard", "Busiest shard");
        for (int shards : new int[] {2, 4, 8}) {
            for (var key : new String[] {"day", "athlete"}) {
                try (var system = system().shards(shards).set(Service.ACTIVITY, "activity.sharding", key).start()) {
                    var api = new Api(system.uri(Service.GATEWAY));
                    for (int i = 0; i < 1000; i++) {
                        api.athlete("athlete-" + i, "ZA");
                        var run = Course.run(i).points(2, FIVE_SECONDS, START.plusSeconds(20L * i));
                        api.save("athlete-" + i, "RUN", run, run.getLast().at());
                    }
                    var counts = new long[shards];
                    for (int s = 0; s < shards; s++) {
                        try (var connection = system.shard(s); var statement = connection.createStatement();
                             var rs = statement.executeQuery("SELECT count(*) FROM activities")) {
                            rs.next();
                            counts[s] = rs.getLong(1);
                        }
                    }
                    table.row(shards, key, Arrays.toString(counts).replaceAll("[\\[\\]]", ""),
                            "%.0f%%".formatted(Arrays.stream(counts).max().orElseThrow() / 10.0));
                }
            }
        }
        table.write("shard-shares");
    }

    /** Episode 8: one friend, polling as often as points come. */
    @Test
    void liveTraffic() throws Exception {
        var table = new Table("Run", "Points", "full-route: points sent", "n(n + 1) / 2", "since-cursor: points sent");
        int[] minutes = {10, 30, 60, 120};
        var sent = new long[2][minutes.length];
        for (int option = 0; option < 2; option++) {
            try (var system = system().set(Service.LIVE, "live.poll", option == 0 ? "full-route" : "since-cursor")
                    .start()) {
                var api = new Api(system.uri(Service.GATEWAY));
                for (int m = 0; m < minutes.length; m++) {
                    var athlete = "athlete-" + m;
                    api.athlete(athlete, "ZA");
                    var phone = system.bean(Service.PHONE, Phones.class).of(athlete);
                    phone.start("RUN", true, START);
                    Api.Live last = null;
                    for (var fix : Course.run(m).points(minutes[m] * 12, FIVE_SECONDS, START)) {
                        phone.gps(fix);
                        last = api.live(athlete, athlete, last);
                        sent[option][m] += last.points().size();
                    }
                }
            }
        }
        for (int m = 0; m < minutes.length; m++) {
            long n = minutes[m] * 12L;
            table.row(minutes[m] + " min", n, sent[0][m], n * (n + 1) / 2, sent[1][m]);
        }
        table.write("live-traffic");
    }

    /** Episode 8b: the longest freeze on the friend's screen, by how far behind it plays. */
    @Test
    void playbackDelays() throws Exception {
        int[] delays = {0, 4, 6, 8, 10, 12, 14};
        var header = new java.util.ArrayList<>(java.util.List.of("A point arrives after up to", "Needed delay"));
        Arrays.stream(delays).forEach(d -> header.add(d + " s behind"));
        var table = new Table(header.toArray(String[]::new));
        try (var system = system().start()) {
            var api = new Api(system.uri(Service.GATEWAY));
            for (int jitter : new int[] {0, 2, 4, 6}) {
                // Polls come 2 s after each point is due: one that took longer is fetched by the next poll, 5 s later.
                int fetched = jitter <= 2 ? 2 : 7;
                var row = new java.util.ArrayList<Object>(java.util.List.of(jitter + " s", "5 + " + fetched + " = "
                        + (5 + fetched) + " s"));
                for (int delay : delays) {
                    var seen = Following.watch(api, new BufferedPlayback(Duration.ofSeconds(delay)),
                            "j" + jitter + "-d" + delay, START, Duration.ofMinutes(10), FIVE_SECONDS,
                            Duration.ofSeconds(jitter), FIVE_SECONDS, Duration.ofSeconds(2));
                    row.add("%.1f s".formatted(seen.longestFreeze().toMillis() / 1000.0));
                }
                table.row(row.toArray());
            }
        }
        table.write("playback-delays");
    }

    /** Episodes 11 and 12: what one read costs as activities are added. */
    @Test
    void leaderboardReads() throws Exception {
        int[] sizes = {1_000, 5_000, 20_000};
        var rows = new long[sizes.length];
        var commands = new double[2][sizes.length];
        var bytes = new long[2][sizes.length];
        for (int option = 0; option < 2; option++) {
            // The union's lifetime is zero-ish here: every read of day-buckets pays for its own merge, the worst case.
            try (var system = system().set(Service.LEADERBOARD, "leaderboard.read", "query")
                    .set(Service.LEADERBOARD, "leaderboard.union-ttl", "1ms")
                    .set(Service.LEADERBOARD, "leaderboard.window", option == 0 ? "activity-scan" : "day-buckets")
                    .start()) {
                var api = new Api(system.uri(Service.GATEWAY));
                var events = system.bean(Service.LEADERBOARD, ActivityEvents.class);
                var random = new Random(1);
                int added = 0;
                for (int s = 0; s < sizes.length; s++) {
                    for (; added < sizes[s]; added++) {
                        var ended = START.minus(Duration.ofMinutes(random.nextInt(10 * 24 * 60)));
                        var athlete = random.nextInt(2_000);
                        events.apply(new ActivityEvent(ActivityIds.at(ended), "athlete-" + athlete,
                                athlete % 2 == 0 ? "ZA" : "KE", "RUN", "COMPLETE", ended, 3_000 + random.nextInt(9_000),
                                2));
                    }
                    if (option == 0) {
                        assert system.bean(Service.LEADERBOARD, Totals.class) instanceof QueryTotals;
                        long before = RowsRead.byLeaderboard(system);
                        for (int i = 0; i < 10; i++) {
                            api.top("RUN", "world", "all-time", 10);
                        }
                        rows[s] = (RowsRead.byLeaderboard(system) - before) / 10;
                    }
                    long c = Redis.commands();
                    long b = Redis.bytesSent();
                    for (int i = 0; i < 10; i++) {
                        Thread.sleep(5);                                 // past the union's lifetime
                        api.top("RUN", "ZA", "week", 10);
                    }
                    commands[option][s] = (Redis.commands() - c) / 10.0;
                    bytes[option][s] = (Redis.bytesSent() - b) / 10;
                }
            }
        }
        var table = new Table("Activities (10 days)", "all-time, query: rows", "week, activity-scan: commands",
                "bytes", "week, day-buckets: commands", "bytes");
        for (int s = 0; s < sizes.length; s++) {
            table.row(sizes[s], rows[s], "%.0f".formatted(commands[0][s]), bytes[0][s],
                    "%.0f".formatted(commands[1][s]), bytes[1][s]);
        }
        table.write("leaderboard-reads");
    }
}
