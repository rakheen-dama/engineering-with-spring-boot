package com.engineeringwithspringboot.topk.systemtests.support;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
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
 * The whole design in this JVM: every service its own Spring context, on its own port, with its own config file
 * ({@code spring.config.name}); counter-service with its own shard databases (fresh for each system, created as its
 * own user's from template1), and the system's own topics and Redis key prefixes. Ports are reserved before anything
 * starts. Options are the services' configuration properties; test seams are beans handed to one service. A service
 * can be stopped and started again (on the same port) mid-test.
 */
public final class SystemUnderTest implements AutoCloseable {

    private static final AtomicInteger SYSTEMS = new AtomicInteger();
    private static final String NO_DATABASE = "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,"
            + "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration";

    public static final class Builder {

        private final Map<Service, Map<String, String>> properties = new EnumMap<>(Service.class);
        private final Map<Service, List<Object>> beans = new EnumMap<>(Service.class);
        private int shards = 1;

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

        /** counter-service's shard databases (episode 7); one by default, as in the source's first design. */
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
    private final Map<Service, ConfigurableApplicationContext> running = new EnumMap<>(Service.class);
    private final Map<Service, Integer> ports = new EnumMap<>(Service.class);

    private SystemUnderTest(Builder options) {
        this.options = options;
        for (var service : Service.values()) {
            ports.put(service, freePort());
        }
        createShards();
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

    /**
     * Whether a request sent twice with one key counts once (episode 11): the services' defaults, unless a test
     * chose otherwise. The records must carry the key, and only exact counts drop a second copy (sketches don't).
     */
    public boolean countsRequestsOnce() {
        return option(Service.INGEST, "ingest.requests", "transactional").equals("transactional")
                && option(Service.COUNTER, "counter.dedupe", "request-key").equals("request-key")
                && option(Service.COUNTER, "counter.mode", "exact").equals("exact");
    }

    private String option(Service service, String key, String byDefault) {
        return options.properties.getOrDefault(service, Map.of()).getOrDefault(key, byDefault);
    }

    /** A superuser connection to one of counter-service's shards in this system (to read what Postgres reports). */
    public java.sql.Connection shard(int index) throws SQLException {
        return java.sql.DriverManager.getConnection(Infra.jdbcUrl(shardDatabase(index)), "postgres", "postgres");
    }

    /**
     * Lets counter-service into its shard databases, or shuts it out and drops its open connections (an outage of
     * its databases). From the default database: a database closed to connections is closed to the superuser too.
     */
    public void shardConnections(boolean allowed) {
        try (var connection = Infra.superuser(); var statement = connection.createStatement()) {
            for (int i = 0; i < options.shards; i++) {
                statement.execute("ALTER DATABASE " + shardDatabase(i) + " ALLOW_CONNECTIONS " + allowed);
                if (!allowed) {
                    statement.execute("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '"
                            + shardDatabase(i) + "'");
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public String topic(String name) {
        return name + ".s" + id;
    }

    public String viewsTopic() {
        return topic("views");
    }

    /** counter-service's Redis key prefix in this system (episode 10's sketches). */
    public String sketchPrefix() {
        return "approx:s" + id + ":";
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
        // Shared classpath: each context would find the others' auto-configuration. Nobody but counter-service has a
        // database, and counter-service makes its own pools (its config file says the same).
        p.put("spring.autoconfigure.exclude", NO_DATABASE);
        if (service != Service.GATEWAY) {
            p.put("spring.cloud.gateway.server.webmvc.form-filter.enabled", "false");
        }
        switch (service) {
            case COUNTER -> {
                p.put("counter.topics.views", viewsTopic());
                p.put("counter.topics.snapshots", topic("topk.snapshots"));
                p.put("counter.group", "counter-service-" + id);
                for (int i = 0; i < options.shards; i++) {
                    p.put("counter.database.urls[" + i + "]", Infra.jdbcUrl(shardDatabase(i)));
                }
                p.put("counter.redis.uri", Infra.redisUri());
                p.put("counter.redis.prefix", sketchPrefix());
                p.put("counter.flush-interval", "200ms");
                p.put("counter.publish-interval", "300ms");
            }
            case TOPK -> {
                p.put("topk.topics.snapshots", topic("topk.snapshots"));
                p.put("topk.group", "topk-service-" + id);
                p.put("topk.counter.url", uri(Service.COUNTER).toString());
                p.put("topk.redis.uri", Infra.redisUri());
                p.put("topk.redis.prefix", "topk:s" + id + ":");
            }
            case INGEST -> p.put("ingest.topic", viewsTopic());
            case GATEWAY -> {
                p.put("gateway.services.ingest", uri(Service.INGEST).toString());
                p.put("gateway.services.topk", uri(Service.TOPK).toString());
            }
        }
        p.putAll(options.properties.getOrDefault(service, Map.of()));
        return p;
    }

    private String shardDatabase(int index) {
        return "counter_s" + id + "_" + index;
    }

    /** This system's shard databases: from template1 (TimescaleDB in it), owned by counter, closed to others. */
    private void createShards() {
        try (var connection = Infra.superuser(); var statement = connection.createStatement()) {
            for (int i = 0; i < options.shards; i++) {
                statement.execute("CREATE DATABASE " + shardDatabase(i) + " OWNER counter");
                statement.execute("REVOKE CONNECT ON DATABASE " + shardDatabase(i) + " FROM PUBLIC");
                statement.execute("GRANT CONNECT ON DATABASE " + shardDatabase(i) + " TO counter");
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static int freePort() {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
