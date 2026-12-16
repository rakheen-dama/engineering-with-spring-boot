package com.engineeringwithspringboot.newsaggregator.systemtests.support;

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
 * ({@code spring.config.name}), its own databases (fresh for each system), and the system's own topics, Redis key
 * prefix and bucket. Ports are reserved before anything starts, so services can name each other in any order (the
 * hub's callback is the gateway, which starts last). Options are the services' configuration properties; test seams
 * are beans handed to one service. A service can be stopped and started again (on the same port) mid-test, and a
 * second instance of one can be started (episode 8).
 */
public final class SystemUnderTest implements AutoCloseable {

    private static final AtomicInteger SYSTEMS = new AtomicInteger();

    public static final class Builder {

        private final Map<Service, Map<String, String>> properties = new EnumMap<>(Service.class);
        private final Map<Service, List<Object>> beans = new EnumMap<>(Service.class);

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

        /**
         * Starts every service. Ports are reserved before the services start, so another process on this machine
         * can take one in between; that service then fails to bind, and the whole system starts again on new
         * ports (its peers were configured with the old ones).
         */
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
    /** Running contexts by instance name: the service's name, or a name given to an extra instance. */
    private final Map<String, ConfigurableApplicationContext> running = new LinkedHashMap<>();
    private final Map<String, Integer> ports = new LinkedHashMap<>();

    private SystemUnderTest(Builder options) {
        this.options = options;
        for (var service : Service.values()) {
            ports.put(service.name(), freePort());
        }
        createDatabases();
    }

    public int id() {
        return id;
    }

    public URI uri(Service service) {
        return uri(service.name());
    }

    /**
     * Every service listens on 127.0.0.1 only and is called there, never "localhost": with a wildcard listener,
     * another process on this machine could bind 127.0.0.1 on the same port and answer instead (a test once got a
     * 503 "Proxy key is incorrect" from something that wasn't ours).
     */
    public URI uri(String instance) {
        return URI.create("http://127.0.0.1:" + ports.get(instance));
    }

    public <T> T bean(Service service, Class<T> type) {
        return running.get(service.name()).getBean(type);
    }

    /** A superuser connection to one service's database in this system (to read what the service stored). */
    public java.sql.Connection connect(Service service) throws SQLException {
        return java.sql.DriverManager.getConnection(Infra.jdbcUrl(database(service)), "postgres", "postgres");
    }

    /** A topic's name in this system ({@code news.articles} is {@code news.articles.s<id>}). */
    public String topic(String name) {
        return name + ".s" + id;
    }

    /** feed-service's consumer group in this system. */
    public String feedGroup() {
        return "feed-service-" + id;
    }

    /** The Redis key prefix and the bucket of this system. */
    public String redisPrefix() {
        return "s" + id + ":";
    }

    public String bucket() {
        return "thumbnails-s" + id;
    }

    /** Starts (or starts again, on the port it had) one service. */
    public void start(Service service) {
        start(service, service.name());
    }

    /** Starts another instance of a service, sharing its database and consumer groups; returns its URI. */
    public URI startInstance(Service service, String name) {
        ports.computeIfAbsent(name, n -> freePort());
        start(service, name);
        return uri(name);
    }

    private void start(Service service, String name) {
        var args = new ArrayList<String>();
        properties(service, ports.get(name)).forEach((k, v) -> args.add("--" + k + "=" + v));
        var beans = options.beans.getOrDefault(service, List.of());
        var context = new SpringApplicationBuilder(service.main)
                .properties("spring.config.name=" + service.configName)
                .initializers(ctx -> {
                    for (int i = 0; i < beans.size(); i++) {
                        ctx.getBeanFactory().registerSingleton("testSeam" + i, beans.get(i));
                    }
                })
                .run(args.toArray(String[]::new));
        running.put(name, context);
    }

    /** Stops one service, as a crash or a deploy would (its port stays reserved for {@link #start}). */
    public void stop(Service service) {
        stop(service.name());
    }

    public void stop(String instance) {
        var context = running.remove(instance);
        if (context != null) {
            context.close();
        }
    }

    @Override
    public void close() {
        var names = new ArrayList<>(running.keySet());
        for (int i = names.size() - 1; i >= 0; i--) {
            stop(names.get(i));
        }
    }

    private Map<String, String> properties(Service service, int port) {
        var p = new LinkedHashMap<String, String>();
        p.put("server.port", String.valueOf(port));
        p.put("server.address", "127.0.0.1");
        p.put("spring.kafka.bootstrap-servers", Infra.kafka());
        p.put("management.tracing.export.enabled", "false");
        p.put("management.otlp.metrics.export.enabled", "false");
        p.put("logging.level.org.apache.kafka", "WARN");
        // Shared classpath: each context would find the others' auto-configuration. Without a database, no JDBC or
        // Flyway; outside the gateway, no gateway form filter (it rewraps every form POST, the hub's included, and
        // the hub's @RequestParams came back empty).
        var exclude = new ArrayList<String>();
        if (service.database != null) {
            p.put("spring.datasource.url", Infra.jdbcUrl(database(service)));
            p.put("spring.datasource.hikari.maximum-pool-size", "10");
        } else {
            exclude.add("org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration");
            exclude.add("org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration");
        }
        if (service != Service.GATEWAY) {
            p.put("spring.cloud.gateway.server.webmvc.form-filter.enabled", "false");
        }
        p.put("spring.autoconfigure.exclude", String.join(",", exclude));
        switch (service) {
            case PUBLISHERS -> {
                p.put("publishers.base-url", uri(Service.PUBLISHERS).toString());
                p.put("publishers.image-hold-max", "30s");
            }
            case INGESTION -> {
                p.put("ingestion.topic", topic("news.articles"));
                // Test-sized timings: every publisher is polled about twice a second, whatever its tier (episode 4's
                // contract sets the real intervals and drives the loop with its own clock).
                p.put("ingestion.tick", "100ms");
                p.put("ingestion.fetch-timeout", "2s");
                for (var interval : List.of("slow", "fast", "high", "medium", "low")) {
                    p.put("ingestion.polling." + interval, "500ms");
                }
                p.put("ingestion.push.callback-base", uri(Service.GATEWAY).toString());
                p.put("ingestion.push.fallback", "500ms");
                p.put("ingestion.thumbnails.media-url", uri(Service.MEDIA).toString());
                p.put("ingestion.thumbnails.timeout", "3s");
                p.put("ingestion.egress.allowed-hosts", "127.0.0.1:" + ports.get("PUBLISHERS"));   // the stand-in
            }
            case MEDIA -> {
                p.put("media.topics.articles", topic("news.articles"));
                p.put("media.topics.thumbnails", topic("news.thumbnails"));
                p.put("media.group", "media-service-" + id);
                p.put("media.public-url", uri(Service.GATEWAY).toString());
                p.put("media.fetch-timeout", "2s");
                p.put("media.storage.endpoint", Infra.rustfs());
                p.put("media.storage.bucket", bucket());
                p.put("media.storage.public-base-url", Infra.edge());
                p.put("media.egress.allowed-hosts", "127.0.0.1:" + ports.get("PUBLISHERS"));       // its images
            }
            case FEED -> {
                p.put("feed.topics.articles", topic("news.articles"));
                p.put("feed.topics.thumbnails", topic("news.thumbnails"));
                p.put("feed.group", feedGroup());
                var nodes = Infra.redisNodes();
                for (int i = 0; i < nodes.size(); i++) {
                    p.put("feed.redis.nodes[" + i + "]", nodes.get(i));
                }
                p.put("feed.redis.prefix", redisPrefix());
            }
            case GATEWAY -> {
                p.put("gateway.services.feed", uri(Service.FEED).toString());
                p.put("gateway.services.ingestion", uri(Service.INGESTION).toString());
                p.put("gateway.services.media", uri(Service.MEDIA).toString());
            }
        }
        p.putAll(options.properties.getOrDefault(service, Map.of()));
        return p;
    }

    private String database(Service service) {
        return service.database + "_s" + id;
    }

    /** A fresh database per service for this system, owned by that service's user and closed to every other. */
    private void createDatabases() {
        try (var connection = Infra.superuser(); var statement = connection.createStatement()) {
            for (var service : Service.values()) {
                if (service.database != null) {
                    statement.execute("CREATE DATABASE " + database(service) + " OWNER " + service.database);
                    statement.execute("REVOKE CONNECT ON DATABASE " + database(service) + " FROM PUBLIC");
                }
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
