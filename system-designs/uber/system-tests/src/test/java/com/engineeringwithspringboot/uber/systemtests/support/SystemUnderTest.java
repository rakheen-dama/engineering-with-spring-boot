package com.engineeringwithspringboot.uber.systemtests.support;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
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
 * The whole design in this JVM: every service, and the city, its own Spring context, on its own port, with its own
 * config file ({@code spring.config.name}); the databases, topics, key prefixes and task queue are this system's own.
 * Ports are reserved before anything starts. Options are the services' configuration properties; test seams are beans
 * handed to one service. A service can be stopped and started again (on the same port) mid-test.
 */
public final class SystemUnderTest implements AutoCloseable {

    private static final AtomicInteger SYSTEMS = new AtomicInteger();
    private static final String NO_DATABASE = "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,"
            + "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration";

    public static final class Builder {

        private final Map<Service, Map<String, String>> properties = new EnumMap<>(Service.class);
        private final Map<Service, List<Object>> beans = new EnumMap<>(Service.class);
        private boolean twoMatching;

        private Builder() {
        }

        /** MATCHING's options hold for MATCHING_2 as well. */
        public Builder set(Service service, String key, Object value) {
            properties.computeIfAbsent(service, s -> new LinkedHashMap<>()).put(key, String.valueOf(value));
            return this;
        }

        public Builder bean(Service service, Object bean) {
            beans.computeIfAbsent(service, s -> new ArrayList<>()).add(bean);
            return this;
        }

        public Builder twoMatchingInstances() {
            this.twoMatching = true;
            return this;
        }

        public SystemUnderTest start() {
            for (int attempt = 1; ; attempt++) {
                var system = new SystemUnderTest(this);
                try {
                    for (var service : Service.values()) {
                        if (service != Service.MATCHING_2 || twoMatching) {
                            system.start(service);
                        }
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

    public String ridesDatabase() {
        return "rides_s" + id;
    }

    public String locationsDatabase() {
        return "locations_s" + id;
    }

    /** location-service's Redis key prefix in this system. */
    public String geoPrefix() {
        return "geo:s" + id + ":";
    }

    public String matchPrefix() {
        return "match:s" + id + ":";
    }

    /** matching-service's task queue, which all its workflow ids begin with. */
    public String taskQueue() {
        return "matching-s" + id;
    }

    public Connection rides() throws SQLException {
        return Infra.superuser(ridesDatabase());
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
        // Shared classpath: each context would find the others' auto-configuration. Only ride-service uses Boot's
        // DataSource.
        if (service != Service.RIDE) {
            p.put("spring.autoconfigure.exclude", NO_DATABASE);
        }
        if (service != Service.GATEWAY) {
            p.put("spring.cloud.gateway.server.webmvc.form-filter.enabled", "false");
        }
        switch (service) {
            case CITY -> {
                p.put("city.gateway-url", uri(Service.GATEWAY).toString());
                p.put("city.auto-drive", "false");               // the contracts drive
                p.put("city.think-time", "50ms");
            }
            case LOCATION -> {
                p.put("location.topics.drivers", topic("drivers"));
                p.put("location.group", "location-service-" + id);
                for (int i = 0; i < Infra.REDIS_NODES; i++) {
                    p.put("location.redis.nodes[" + i + "]", Infra.redis(i));
                }
                p.put("location.redis.prefix", geoPrefix());
                p.put("location.database.url", Infra.jdbcUrl(locationsDatabase()));
            }
            case RIDE -> {
                p.put("spring.datasource.url", Infra.jdbcUrl(ridesDatabase()));
                p.put("rides.topics.requests", topic("ride-requests"));
                p.put("rides.topics.updates", topic("ride-updates"));
                p.put("rides.topics.drivers", topic("drivers"));
                p.put("rides.relay-interval", "50ms");
                p.put("rides.match-within", "20s");
                p.put("rides.maps-url", uri(Service.CITY).toString());
                p.put("rides.matching-url", uri(Service.MATCHING).toString());
            }
            case MATCHING, MATCHING_2 -> {
                p.put("matching.topics.requests", topic("ride-requests"));
                p.put("matching.topics.updates", topic("ride-updates"));
                p.put("matching.group", "matching-service-" + id);
                p.put("matching.offer-window", "2s");
                p.put("matching.retry-every", "200ms");
                p.put("matching.assignment", "greedy");          // each episode shows one thing; 11 and WholeSystem batch
                p.put("matching.temporal.target", Infra.temporal());
                p.put("matching.temporal.task-queue", taskQueue());
                p.put("matching.redis.uri", Infra.redis(0));
                p.put("matching.redis.prefix", matchPrefix());
                p.put("matching.location-url", uri(Service.LOCATION).toString());
                p.put("matching.ride-url", uri(Service.RIDE).toString());
                p.put("matching.push-url", uri(Service.CITY).toString());
            }
            case GATEWAY -> {
                p.put("gateway.services.ride", uri(Service.RIDE).toString());
                p.put("gateway.services.location", uri(Service.LOCATION).toString());
            }
        }
        p.putAll(options.properties.getOrDefault(service == Service.MATCHING_2 ? Service.MATCHING : service, Map.of()));
        return p;
    }

    private String topic(String name) {
        return "uber." + name + ".s" + id;
    }

    /** This system's databases, each owned by its service's user and closed to the others. */
    private void createDatabases() {
        try (var connection = Infra.superuser("postgres"); var statement = connection.createStatement()) {
            create(statement, ridesDatabase(), "ride");
            create(statement, locationsDatabase(), "location");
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
