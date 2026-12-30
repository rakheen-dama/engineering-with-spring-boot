package com.engineeringwithspringboot.uber.systemtests.measure;

import com.engineeringwithspringboot.uber.city.Place;
import com.engineeringwithspringboot.uber.city.phone.Phone.Behaviour;
import com.engineeringwithspringboot.uber.city.phone.Phones;
import com.engineeringwithspringboot.uber.city.ping.AdaptivePings;
import com.engineeringwithspringboot.uber.city.ping.FixedPings;
import com.engineeringwithspringboot.uber.city.ping.PingPolicy;
import com.engineeringwithspringboot.uber.location.LocationStore;
import com.engineeringwithspringboot.uber.location.LocationStore.Ping;
import com.engineeringwithspringboot.uber.location.shard.ByDriver;
import com.engineeringwithspringboot.uber.location.shard.CellAndNeighbours;
import com.engineeringwithspringboot.uber.location.shard.Regions;
import com.engineeringwithspringboot.uber.location.shard.Sharding;
import com.engineeringwithspringboot.uber.systemtests.support.Api;
import com.engineeringwithspringboot.uber.systemtests.support.Infra;
import com.engineeringwithspringboot.uber.systemtests.support.Redis;
import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The README's sweeps that don't need k6. {@code ./gradlew :system-designs:uber:system-tests:measure}. */
@Tag("measurement")
class SweepsTest {

    private static final Place CENTRE = new Place(-26.2041, 28.0473);

    /** Episode 3: what one ping costs, with more and more drivers. */
    @Test
    void costOfAPing() throws Exception {
        var table = new Table("Store", "Drivers", "Pings", "WAL bytes per ping", "Redis scripts per ping");
        for (var store : new String[] {"table", "gist-batched", "redis-geo"}) {
            try (var system = SystemUnderTest.builder().set(Service.LOCATION, "location.store", store)
                    .set(Service.LOCATION, "location.batch-interval", "1s").start()) {
                for (int drivers : new int[] {500, 2_000, 8_000}) {
                    var positions = system.bean(Service.LOCATION, LocationStore.class);
                    round(positions, drivers, 1);
                    Thread.sleep(1_500);
                    long wal = wal();
                    long scripts = Redis.calls("eval");
                    round(positions, drivers, 2);
                    round(positions, drivers, 3);
                    Thread.sleep(1_500);
                    table.row(store, drivers, 2 * drivers, (wal() - wal) / (2 * drivers),
                            "%.1f".formatted((Redis.calls("eval") - scripts) / (2.0 * drivers)));
                }
            }
        }
        table.write("cost-of-a-ping");
    }

    private static void round(LocationStore positions, int drivers, long seq) {
        IntStream.range(0, drivers).parallel().forEach(i -> {
            var at = CENTRE.plus(i % 200 * 100 + 30 * seq, i / 200 * 100);
            positions.ping(new Ping("d" + i, "s", seq, at.lat(), at.lng()));
        });
    }

    /** Episode 3: a search for the nearest ten, with more and more drivers inside the circle. */
    @Test
    void costOfASearch() throws Exception {
        var table = new Table("Drivers in the circle", "µs in Redis, COUNT 10", "µs in Redis, COUNT 10 ANY");
        for (int drivers : new int[] {100, 1_000, 10_000, 100_000}) {
            table.row(drivers, "%.0f".formatted(Redis.geoSearchMicros(CENTRE, 3_000, drivers, 0, false)),
                    "%.0f".formatted(Redis.geoSearchMicros(CENTRE, 3_000, drivers, 0, true)));
        }
        table.write("cost-of-a-search");
        var outside = new Table("Drivers in the circle", "Drivers of the same key outside it", "µs in Redis, COUNT 10");
        for (int others : new int[] {0, 10_000, 100_000}) {
            outside.row(40, others, "%.0f".formatted(Redis.geoSearchMicros(CENTRE, 3_000, 40, others, false)));
        }
        outside.write("cost-of-a-search-outside");
    }

    /** Episode 4: the hour of PingContract, with other thresholds. No services: the policy decides on the phone. */
    @Test
    void pingsAgainstError() throws Exception {
        var table = new Table("Policy", "Pings in the hour", "Against every 5 s", "Worst error (m)", "Longest silence (s)");
        for (int seconds : new int[] {2, 5, 15, 30}) {
            hour(table, "every " + seconds + " s", new FixedPings(Duration.ofSeconds(seconds)));
        }
        for (int metres : new int[] {50, 100, 200, 400}) {
            hour(table, metres + " m or 20 s", new AdaptivePings(metres, Duration.ofSeconds(20)));
        }
        table.write("pings-against-error");
    }

    private static void hour(Table table, String name, PingPolicy policy) {
        double off = 0;
        double worst = 0;
        int since = 0;
        int silence = 0;
        int pings = 1;
        for (int second = 1; second <= 3_600; second++) {
            double speed = second <= 1_200 ? 0 : second <= 2_100 ? 5 : second <= 2_640 ? 30 : 0;
            off += speed;
            since++;
            if (policy.due(Duration.ofSeconds(since), off, speed)) {
                pings++;
                off = 0;
                since = 0;
            }
            worst = Math.max(worst, off);
            silence = Math.max(silence, since);
        }
        table.row(name, pings, "%.0f%%".formatted(100.0 * pings / 721), Math.round(worst), silence);
    }

    /** Episode 7: more and more drivers who don't answer. A minute and ten seconds, at a tenth of the time. */
    @Test
    void silentDrivers() throws Exception {
        var table = new Table("Silent drivers", "Rides", "Offers per ride", "Predicted (1 - p^6) / (1 - p)",
                "Without a driver", "Predicted p^6");
        for (int percent : new int[] {0, 25, 50, 75}) {
            try (var system = SystemUnderTest.builder().set(Service.MATCHING, "matching.offer-window", "1s")
                    .set(Service.RIDE, "rides.match-within", "6500ms").start()) {
                int rides = 200;
                var random = new Random(percent);
                var phones = system.bean(Service.CITY, Phones.class);
                var api = new Api(system.uri(Service.GATEWAY));
                IntStream.range(0, rides).parallel().forEach(ride -> {
                    for (int d = 0; d < 8; d++) {
                        boolean silent;
                        synchronized (random) {
                            silent = random.nextInt(100) < percent;
                        }
                        phones.driver("d-" + ride + "-" + d, corner(ride).plus(10 * d, 0)).thinksFor(Duration.ZERO)
                                .behaves(silent ? Behaviour.SILENT : Behaviour.ACCEPT).ping(Instant.now());
                    }
                });
                var ids = IntStream.range(0, rides).parallel().mapToObj(r -> api.ride("r" + r, corner(r))).toList();
                Thread.sleep(8_000);
                double p = percent / 100.0;
                table.row(percent + "%", rides, "%.2f".formatted(number(system, "SELECT count(*) FROM offers") / rides),
                        "%.2f".formatted((1 - Math.pow(p, 6)) / (1 - p)),
                        "%.1f%%".formatted(100.0 * count(system, ids, "NO_DRIVERS") / rides),
                        "%.1f%%".formatted(100 * Math.pow(p, 6)));
            }
        }
        table.write("silent-drivers");
    }

    private static Place corner(int ride) {
        return CENTRE.plus(12_000 * (ride % 12), 12_000 * (ride / 12));
    }

    private static long count(SystemUnderTest system, java.util.List<UUID> rides, String status) throws SQLException {
        return Math.round(number(system, "SELECT count(*) FROM rides WHERE status = '" + status + "' AND id IN ("
                + rides.stream().map(id -> "'" + id + "'").collect(Collectors.joining(",")) + ")"));
    }

    private static double number(SystemUnderTest system, String sql) throws SQLException {
        try (var connection = system.rides(); var statement = connection.createStatement();
             var rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getDouble(1);
        }
    }

    /** Episode 10: how many shards a search asks, and how evenly the drivers are spread, by the size of a region. */
    @Test
    void shardsPerSearch() throws Exception {
        var table = new Table("Shard key", "Radius (km)", "Regions per search", "Shards per search, of 3", "of 16",
                "Fullest of 16 shards, against the average");
        var random = new Random(10);
        var drivers = IntStream.range(0, 20_000).mapToObj(i -> somewhere(random)).toList();
        var riders = IntStream.range(0, 2_000).mapToObj(i -> somewhere(random)).toList();
        for (int resolution : new int[] {0, 4, 5, 6, 7}) {
            for (int km : new int[] {1, 3, 10}) {
                Sharding three = sharding(resolution, 3);
                Sharding sixteen = sharding(resolution, 16);
                var load = IntStream.range(0, drivers.size()).boxed().collect(Collectors.groupingBy(
                        i -> sixteen.slot("d" + i, sixteen.region(drivers.get(i).lat(), drivers.get(i).lng())).shard(),
                        Collectors.counting()));
                double fullest = load.values().stream().mapToLong(Long::longValue).max().orElse(0) / (drivers.size() / 16.0);
                table.row(resolution == 0 ? "driver" : "H3 cell, resolution " + resolution, km,
                        "%.1f".formatted(riders.stream().mapToInt(r -> sixteen.around(r.lat(), r.lng(), km * 1_000).stream()
                                .map(Sharding.Slot::region).collect(Collectors.toSet()).size()).average().orElse(0)),
                        "%.2f".formatted(asked(three, riders, km)), "%.2f".formatted(asked(sixteen, riders, km)),
                        "%.1fx".formatted(fullest));
            }
        }
        table.write("shards-per-search");
    }

    private static Sharding sharding(int resolution, int shards) {
        return resolution == 0 ? new ByDriver(shards) : new CellAndNeighbours(new Regions(resolution), shards);
    }

    private static double asked(Sharding sharding, java.util.List<Place> riders, int km) {
        return riders.stream().mapToInt(r -> sharding.around(r.lat(), r.lng(), km * 1_000).stream()
                .map(Sharding.Slot::shard).collect(Collectors.toSet()).size()).average().orElse(0);
    }

    private static Place somewhere(Random random) {
        return CENTRE.plus(random.nextDouble(-30_000, 30_000), random.nextDouble(-30_000, 30_000));
    }

    private static long wal() throws SQLException {
        try (var connection = Infra.superuser("postgres"); var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT pg_wal_lsn_diff(pg_current_wal_lsn(), '0/0')::bigint")) {
            rows.next();
            return rows.getLong(1);
        }
    }
}
