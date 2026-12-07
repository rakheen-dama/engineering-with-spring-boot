package com.engineeringwithspringboot.realtimeupdates.measure;

import com.engineeringwithspringboot.realtimeupdates.client.Http;
import com.engineeringwithspringboot.realtimeupdates.client.RoomClient;
import com.engineeringwithspringboot.realtimeupdates.client.Transports;
import java.net.URI;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The measurement for the README's results table. Not a test: it drives a running app
 * ({@code bootRun}) with the same clients the contracts use, one transport at a time:
 * <ol>
 *   <li>{@code clients} subscribers on one room;</li>
 *   <li>active: {@code rate} messages per second for {@code active} seconds. Delivery latency
 *       (POST sent → event read, same clock), HTTP requests the server completed (actuator) and
 *       reads of {@code messages} (Postgres's pg_stat_user_tables);</li>
 *   <li>idle: nothing posted for {@code idle} seconds; requests and reads again.</li>
 * </ol>
 * k6 can't read SSE without a custom build (xk6-sse), so one Java driver measures every transport the same way.
 *
 * <p>{@code ./gradlew :engineering-patterns:real-time-updates:measure -Pargs="clients=1000 rate=10 active=30 idle=30"}
 */
public final class Measure {

    record Row(String strategy, Duration p50, Duration p99, long delivered, long expected,
               double activeRequests, double activeReads, double idleRequests, double idleReads) {
    }

    public static void main(String[] args) throws Exception {
        var options = new HashMap<String, String>(Map.of(
                "base", "http://localhost:8080", "clients", "1000", "rate", "10", "active", "30", "idle", "30",
                "strategies", "poll,long-poll,sse,websocket",
                "db", "jdbc:postgresql://localhost:5432/ewsb", "user", "ewsb", "password", "ewsb"));
        for (var arg : args) {
            var kv = arg.split("=", 2);
            options.put(kv[0], kv[1]);
        }
        var base = URI.create(options.get("base"));
        int clients = Integer.parseInt(options.get("clients"));
        int rate = Integer.parseInt(options.get("rate"));
        var active = Duration.ofSeconds(Long.parseLong(options.get("active")));
        var idle = Duration.ofSeconds(Long.parseLong(options.get("idle")));
        var db = new Db(options.get("db"), options.get("user"), options.get("password"));

        System.out.printf("%d clients on one room, %d msg/s for %ss, then %ss idle. Poll interval %s.%n",
                clients, rate, active.toSeconds(), idle.toSeconds(), Transports.POLL_INTERVAL);
        var rows = new ArrayList<Row>();
        for (var strategy : options.get("strategies").split(",")) {
            System.out.println("== " + strategy);
            rows.add(run(base, db, strategy, clients, rate, active, idle));
        }

        System.out.println();
        System.out.println("| Strategy | p50 | p99 | Delivered | HTTP req/s (active) | DB reads/s (active) | HTTP req/s (idle) | DB reads/s (idle) |");
        System.out.println("|---|---|---|---|---|---|---|---|");
        for (var r : rows) {
            System.out.printf("| `%s` | %d ms | %d ms | %d / %d | %.0f | %.0f | %.1f | %.1f |%n", r.strategy(), r.p50().toMillis(), r.p99().toMillis(),
                    r.delivered(), r.expected(), r.activeRequests(), r.activeReads(), r.idleRequests(), r.idleReads());
        }
    }

    private static Row run(URI base, Db db, String strategy, int count, int rate, Duration active, Duration idle) throws Exception {
        long room = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        var clients = new ArrayList<RoomClient>();
        for (int i = 0; i < count; i++) clients.add(Transports.open(strategy, room, () -> base));
        for (var c : clients) c.awaitConnected();
        Thread.sleep(2_000);

        var sentAt = new HashMap<String, Long>();
        long requests0 = requests(base), reads0 = db.reads();
        long start = System.nanoTime();
        int messages = (int) (rate * active.toSeconds());
        for (int i = 0; i < messages; i++) {
            long due = start + i * 1_000_000_000L / rate;
            long wait = due - System.nanoTime();
            if (wait > 0) Thread.sleep(Duration.ofNanos(wait));
            var body = "m-%d-%d".formatted(room, i);
            sentAt.put(body, System.nanoTime());
            Http.post(base, strategy, room, "measure", body);
        }
        double activeSeconds = (System.nanoTime() - start) / 1e9;
        long requests1 = requests(base), reads1 = db.reads();
        Thread.sleep(3_000); // stragglers (a poll interval and then some)

        long requests2 = requests(base), reads2 = db.reads();
        Thread.sleep(idle);
        long requests3 = requests(base), reads3 = db.reads();

        var latencies = new ArrayList<Long>();
        long delivered = 0;
        for (var c : clients) {
            for (var e : sentAt.entrySet()) {
                var at = c.receivedAtNanos(e.getKey());
                if (at.isPresent()) {
                    delivered++;
                    latencies.add(at.get() - e.getValue());
                }
            }
        }
        for (var c : clients) c.close();
        latencies.sort(null);
        return new Row(strategy, percentile(latencies, 0.50), percentile(latencies, 0.99), delivered, (long) count * messages,
                (requests1 - requests0) / activeSeconds, (reads1 - reads0) / activeSeconds,
                (requests3 - requests2) / (double) idle.toSeconds(), (reads3 - reads2) / (double) idle.toSeconds());
    }

    private static Duration percentile(List<Long> sorted, double p) {
        return sorted.isEmpty() ? Duration.ZERO : Duration.ofNanos(sorted.get((int) Math.ceil(sorted.size() * p) - 1));
    }

    /** HTTP requests the server has completed, all URIs (Spring Boot actuator). */
    private static long requests(URI base) {
        var json = Http.JSON.readTree(Http.get(base.resolve("/actuator/metrics/http.server.requests")));
        for (var m : json.get("measurements")) {
            if (m.get("statistic").asString().equals("COUNT")) return m.get("value").asLong();
        }
        return 0;
    }

    /** Reads of the messages table, as Postgres counts them (published by backends within about a second). */
    private record Db(String url, String user, String password) {
        long reads() throws Exception {
            try (var c = DriverManager.getConnection(url, user, password);
                 var rs = c.createStatement().executeQuery("""
                         SELECT coalesce(seq_scan, 0) + coalesce(idx_scan, 0) FROM pg_stat_user_tables
                         WHERE schemaname = 'real_time_updates' AND relname = 'messages'""")) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private Measure() {
    }
}
