package com.engineeringwithspringboot.showcase.topk.loancounter.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Position;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Four shards and a topic of a test's own, and what it takes to run instances of the service on them. What is counted is read
 * from outside, over connections that don't belong to any instance.
 */
public final class Counter {

    private static final AtomicInteger NUMBER = new AtomicInteger();

    public final List<String> urls;
    public final String topic = "loans-" + ProcessHandle.current().pid() + "-" + NUMBER.incrementAndGet();
    public final Kafka kafka;
    private final List<JdbcClient> shards = new ArrayList<>();

    public Counter(Kafka kafka) {
        this(kafka, 4);
    }

    public Counter(Kafka kafka, int count) {
        this.kafka = kafka;
        this.urls = Postgres.newShards(count);
        urls.forEach(url -> shards.add(JdbcClient.create(new DriverManagerDataSource(url, "counter", Postgres.PASSWORD))));
    }

    /** An instance's variables and settings. */
    public String[] settings(String... more) {
        var settings = new ArrayList<>(List.of("KAFKA_BOOTSTRAP_SERVERS=" + kafka.address(), "COUNTER_DB_URLS=" + String.join(",", urls),
                "COUNTER_DB_PASSWORD=" + Postgres.PASSWORD, "counter.topics.loans=" + topic, "counter.topics.snapshots=" + topic + ".snapshots",
                "spring.kafka.consumer.group-id=" + topic));
        settings.addAll(List.of(more));
        return settings.toArray(String[]::new);
    }

    /** Runs in this process. */
    public App app(String... more) {
        return new App(settings(more));
    }

    public JdbcClient shard(int index) {
        return shards.get(index);
    }

    /** Opens a shard to connections, or closes it and ends those that there are. */
    public void open(int shard, boolean open) {
        var name = urls.get(shard).substring(urls.get(shard).lastIndexOf('/') + 1);
        try (var connection = Postgres.as("postgres", "postgres", "postgres"); var statement = connection.createStatement()) {
            statement.execute("ALTER DATABASE " + name + " ALLOW_CONNECTIONS " + open);
            if (!open) {
                statement.execute("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '" + name + "'");
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Closes these shards to connections, and ends all those that there are in the same moment. */
    public void close(List<Integer> closing) {
        var names = closing.stream().map(shard -> urls.get(shard).substring(urls.get(shard).lastIndexOf('/') + 1)).toList();
        try (var connection = Postgres.as("postgres", "postgres", "postgres"); var statement = connection.createStatement()) {
            for (var name : names) {
                statement.execute("ALTER DATABASE " + name + " ALLOW_CONNECTIONS false");
            }
            statement.execute("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname IN ('" + String.join("', '", names) + "')");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Of all shards together, title by title. */
    public Map<String, Long> ever() {
        var ever = new HashMap<String, Long>();
        shards.forEach(shard -> ever(shard).forEach((title, loans) -> ever.merge(title, loans, Long::sum)));
        return ever;
    }

    public static Map<String, Long> ever(JdbcClient shard) {
        var ever = new HashMap<String, Long>();
        shard.sql("SELECT title_id, loans FROM loans_ever").query(row -> {
            ever.put(row.getString(1), row.getLong(2));
        });
        return ever;
    }

    /** The sum over all shards. */
    public long sum(String query) {
        return shards.stream().mapToLong(shard -> shard.sql(query).query(Long.class).single()).sum();
    }

    public List<Position> positions() {
        return shards.stream().flatMap(shard -> Position.all(shard).stream()).toList();
    }

    /** The oldest mark; the beginning of time if there isn't one for every partition. */
    public Instant countedUpTo() {
        var marks = positions().stream().map(Position::countedUpTo).toList();
        return marks.size() < 4 || marks.contains(null) ? Instant.MIN : marks.stream().min(Instant::compareTo).orElseThrow();
    }

    /** Until the marks say that everything handed in before now is counted. */
    public void awaitCounted() {
        var now = Instant.now();
        await("counted up to " + now).atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(100)).ignoreExceptions()
                .until(() -> countedUpTo().isAfter(now));
    }

    /** Once everything is counted: each loan once, in every table that keeps it. */
    public void assertExact(Desks desks) {
        awaitCounted();
        var truth = desks.truth();
        long loans = truth.values().stream().mapToLong(Long::longValue).sum();
        assertThat(ever()).isEqualTo(truth);
        for (var total : List.of("SELECT coalesce(sum(loans), 0) FROM loans_by_hour", "SELECT coalesce(sum(loans), 0) FROM loans_by_day",
                "SELECT coalesce(sum(loans), 0) FROM loans_by_month", "SELECT coalesce(sum(loans), 0) FROM window_totals WHERE kind = 'ever'",
                "SELECT coalesce(sum(loans), 0) FROM window_totals WHERE kind = 'hour'", "SELECT loans FROM tallies")) {
            assertThat(sum(total)).as(total).isEqualTo(loans);
        }
        assertThat(sum("SELECT count(*) FROM gaps")).as("gaps").isZero();
        assertThat(sum("SELECT count(*) FROM set_aside")).as("set aside").isZero();
    }
}
