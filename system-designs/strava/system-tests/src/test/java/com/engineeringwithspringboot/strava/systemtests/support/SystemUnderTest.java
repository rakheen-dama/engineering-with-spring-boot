package com.engineeringwithspringboot.strava.systemtests.support;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * The whole design in this JVM: every service, and the phones, its own Spring context, on its own port, with its own
 * config file ({@code spring.config.name}); the databases, topics, key prefixes and phone storage are this system's
 * own. Ports are reserved before anything starts. Options are the services' configuration properties; test seams are
 * beans handed to one service. A service can be stopped and started again (on the same port) mid-test.
 */
public final class SystemUnderTest implements AutoCloseable {

    private static final AtomicInteger SYSTEMS = new AtomicInteger();
    private static final String NO_DATABASE = "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,"
            + "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration";

    public static final class Builder {

        private final Map<Service, Map<String, String>> properties = new EnumMap<>(Service.class);
        private final Map<Service, List<Object>> beans = new EnumMap<>(Service.class);
        private int shards = 2;

        private Builder() {
        }

        public Builder set(Service service, String key, Object value) {
            properties.computeIfAbsent(service, s -> new LinkedHashMap<>()).put(key, String.valueOf(value));
            return this;
        }

        public Builder bean(Service service, Object bean) {
            beans.computeIfAbsent(service, s -> new ArrayList<>()).add(bean);
            return this;
        }

        /** activity-service's shard databases. */
        public Builder shards(int shards) {
            this.shards = shards;
            return this;
        }

        public SystemUnderTest start() {
            for (int attempt = 1; ; attempt++) {
                var system = new SystemUnderTest(this);
                try {
                    for (var service : Service.values()) {
                        system.start(service);
                    }
                    return system;
                } catch (RuntimeException e) {
                    system.close();
                    if (attempt == 3 || !portTaken(e)) {
                        throw e;
                    }
                }
            }
        }

        private static boolean portTaken(Throwable e) {
            for (var t = e; t != null; t = t.getCause()) {
                if (t instanceof java.net.BindException || t.getClass().getSimpleName().equals("PortInUseException")) {
                    return true;
                }
            }
            return false;
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    private final int id = SYSTEMS.incrementAndGet();
    private final Builder options;
    private final Path phoneStorage;
    private final Map<Service, ConfigurableApplicationContext> running = new EnumMap<>(Service.class);
    private final Map<Service, Integer> ports = new EnumMap<>(Service.class);

    private SystemUnderTest(Builder options) {
        this.options = options;
        for (var service : Service.values()) {
            ports.put(service, freePort());
        }
        try {
            this.phoneStorage = Files.createTempDirectory("ewsb-strava-phones");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        createDatabases();
    }

    /**
     * Every service listens on 127.0.0.1 only and is called there, never "localhost" (another process could bind
     * 127.0.0.1 on a wildcard-bound port and answer instead).
     */
    public URI uri(Service service) {
        return URI.create("http://127.0.0.1:" + ports.get(service));
    }

    public <T> T bean(Service service, Class<T> type) {
        return running.get(service).getBean(type);
    }

    public int shards() {
        return options.shards;
    }

    /** A superuser connection to one of activity-service's shards (to read what Postgres reports). */
    public Connection shard(int index) throws SQLException {
        return Infra.superuser(shardDatabase(index));
    }

    public Connection leaderboardDatabase() throws SQLException {
        return Infra.superuser(leaderboardDatabaseName());
    }

    public String shardDatabase(int index) {
        return "activity_s" + id + "_" + index;
    }

    public String leaderboardDatabaseName() {
        return "leaderboard_s" + id;
    }

    public String topic(String name) {
        return "strava." + name + ".s" + id;
    }

    public String leaderboardGroup() {
        return "leaderboard-service-" + id;
    }

    /** leaderboard-service's Redis key prefix in this system. */
    public String boardPrefix() {
        return "board:s" + id + ":";
    }

    public String livePrefix() {
        return "live:s" + id + ":";
    }

    /** Where the phones keep their journals. */
    public Path phoneStorage() {
        return phoneStorage;
    }

    public void start(Service service) {
        var args = new ArrayList<String>();
        properties(service).forEach((k, v) -> args.add("--" + k + "=" + v));
        var beans = options.beans.getOrDefault(service, List.of());
        var context = new SpringApplicationBuilder(service.main)
                .properties("spring.config.name=" + service.configName)
                .initializers(ctx -> {
                    for (int i = 0; i < beans.size(); i++) {
                        ctx.getBeanFactory().registerSingleton("testSeam" + i, beans.get(i));
                    }
                })
                .run(args.toArray(String[]::new));
        running.put(service, context);
    }

    /** Stops one service, as a crash or a deploy would (its port stays reserved for {@link #start}). */
    public void stop(Service service) {
        var context = running.remove(service);
        if (context != null) {
            context.close();
        }
    }

    @Override
    public void close() {
        var services = new ArrayList<>(running.keySet());
        for (int i = services.size() - 1; i >= 0; i--) {
            stop(services.get(i));
        }
    }

    private Map<String, String> properties(Service service) {
        var p = new LinkedHashMap<String, String>();
        p.put("server.port", String.valueOf(ports.get(service)));
        p.put("server.address", "127.0.0.1");
        p.put("spring.kafka.bootstrap-servers", Infra.kafka());
        p.put("management.tracing.export.enabled", "false");
        p.put("management.otlp.metrics.export.enabled", "false");
        p.put("logging.level.org.apache.kafka", "WARN");
        // Shared classpath: each context would find the others' auto-configuration. Only leaderboard-service uses
        // Boot's DataSource; activity-service makes its own pools (its config file says the same).
        if (service != Service.LEADERBOARD) {
            p.put("spring.autoconfigure.exclude", NO_DATABASE);
        }
        if (service != Service.GATEWAY) {
            p.put("spring.cloud.gateway.server.webmvc.form-filter.enabled", "false");
        }
        switch (service) {
            case ACTIVITY -> {
                for (int i = 0; i < options.shards; i++) {
                    p.put("activity.database.urls[" + i + "]", Infra.jdbcUrl(shardDatabase(i)));
                }
                p.put("activity.database.pool-size", "6");
                p.put("activity.topics.activities", topic("activities"));
                p.put("activity.topics.friendships", topic("friendships"));
                p.put("activity.relay-interval", "50ms");
                p.put("activity.archive-cron", "-");           // the contracts run the jobs themselves
                p.put("activity.sweep-cron", "-");
                p.put("activity.storage.bucket", "routes-s" + id);
                p.put("activity.live-url", uri(Service.LIVE).toString());
                p.put("activity.leaderboard-url", uri(Service.LEADERBOARD).toString());
            }
            case LIVE -> {
                p.put("live.topics.friendships", topic("friendships"));
                p.put("live.redis.uri", Infra.redisUri());
                p.put("live.redis.prefix", livePrefix());
                p.put("live.friends-check", "200ms");
                p.put("live.group", "live-service-" + id);
            }
            case LEADERBOARD -> {
                p.put("spring.datasource.url", Infra.jdbcUrl(leaderboardDatabaseName()));
                p.put("spring.kafka.consumer.group-id", leaderboardGroup());
                p.put("leaderboard.topics.activities", topic("activities"));
                p.put("leaderboard.redis.uri", Infra.redisUri());
                p.put("leaderboard.redis.prefix", boardPrefix());
                p.put("leaderboard.rebuild-check", "200ms");
                p.put("leaderboard.union-ttl", "500ms");
            }
            case GATEWAY -> {
                p.put("gateway.services.activity", uri(Service.ACTIVITY).toString());
                p.put("gateway.services.live", uri(Service.LIVE).toString());
                p.put("gateway.services.leaderboard", uri(Service.LEADERBOARD).toString());
            }
            case PHONE -> {
                p.put("phone.gateway-url", uri(Service.GATEWAY).toString());
                p.put("phone.storage-dir", phoneStorage.toString());
                p.put("phone.auto-sync", "false");            // the contracts say when
                p.put("phone.backoff", "20ms");
            }
        }
        p.putAll(options.properties.getOrDefault(service, Map.of()));
        return p;
    }

    /** This system's databases, each owned by its service's user and closed to the others. */
    private void createDatabases() {
        try (var connection = Infra.superuser("postgres"); var statement = connection.createStatement()) {
            for (int i = 0; i < options.shards; i++) {
                create(statement, shardDatabase(i), "activity");
            }
            create(statement, leaderboardDatabaseName(), "leaderboard");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void create(java.sql.Statement statement, String database, String owner) throws SQLException {
        statement.execute("CREATE DATABASE " + database + " OWNER " + owner);
        statement.execute("REVOKE CONNECT ON DATABASE " + database + " FROM PUBLIC");
        statement.execute("GRANT CONNECT ON DATABASE " + database + " TO " + owner);
    }

    private static int freePort() {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
