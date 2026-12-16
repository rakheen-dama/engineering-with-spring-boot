package com.engineeringwithspringboot.youtube.systemtests.support;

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
 * ({@code spring.config.name}), and the system's own database, bucket, Redis key prefix and Temporal task queue.
 * Options are the services' configuration properties; test seams are beans handed to one service. A service can be
 * stopped and started again mid-test, and more processing instances can join (episode 4).
 */
public final class SystemUnderTest implements AutoCloseable {

    private static final AtomicInteger SYSTEMS = new AtomicInteger();

    /** What processing-service presents on video-service's /internal/** (and the tests, to read its stats). */
    public static final String INTERNAL_TOKEN = "test-internal-token";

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

        /** Starts every service; on a port taken in between reserving and binding, the whole system again. */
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
    private final Map<String, ConfigurableApplicationContext> running = new LinkedHashMap<>();
    private final Map<String, Integer> ports = new LinkedHashMap<>();

    private SystemUnderTest(Builder options) {
        this.options = options;
        for (var service : Service.values()) {
            ports.put(service.name(), freePort());
        }
        createDatabases();
        Infra.EVENTS.register(bucket(), uri(Service.PROCESSING));
    }

    /**
     * Every service listens on 127.0.0.1 only and is called there: with a wildcard listener, another process on this
     * machine could bind 127.0.0.1 on the same port and answer instead.
     */
    public URI uri(Service service) {
        return uri(service.name());
    }

    public URI uri(String instance) {
        return URI.create("http://127.0.0.1:" + ports.get(instance));
    }

    public <T> T bean(Service service, Class<T> type) {
        return running.get(service.name()).getBean(type);
    }

    /** A superuser connection to video-service's database in this system. */
    public java.sql.Connection connectVideos() throws SQLException {
        return java.sql.DriverManager.getConnection(Infra.jdbcUrl(database(Service.VIDEO)), "postgres", "postgres");
    }

    /** This system's bucket (bucket names: lowercase, dots and hyphens). */
    public String bucket() {
        return "videos-s" + id;
    }

    /** The prefix of this system's Redis keys (video-service's cache and playback positions). */
    public String redisPrefix() {
        return "s" + id + ":";
    }

    public String taskQueue() {
        return "video-processing-s" + id;
    }

    public void start(Service service) {
        start(service, service.name());
    }

    /** Starts another instance of a service (more processing workers); returns its URI. */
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

    /** Stops one instance, as a crash or a deploy would (its port stays reserved for {@link #start}). */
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
        Infra.EVENTS.unregister(bucket());
    }

    private Map<String, String> properties(Service service, int port) {
        var p = new LinkedHashMap<String, String>();
        p.put("server.port", String.valueOf(port));
        p.put("server.address", "127.0.0.1");
        p.put("management.tracing.export.enabled", "false");
        p.put("spring.docker.compose.enabled", "false");
        var exclude = new ArrayList<String>();
        if (service.database != null) {
            p.put("spring.datasource.url", Infra.jdbcUrl(database(service)));
            p.put("spring.datasource.hikari.maximum-pool-size", "10");
        } else {
            // Shared classpath: without a database of its own, no JDBC, Flyway or Redis.
            exclude.add("org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration");
            exclude.add("org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration");
            exclude.add("org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration");
            exclude.add("org.springframework.boot.data.redis.autoconfigure.DataRedisRepositoriesAutoConfiguration");
        }
        if (service != Service.GATEWAY) {
            p.put("spring.cloud.gateway.server.webmvc.form-filter.enabled", "false");
        }
        p.put("spring.autoconfigure.exclude", String.join(",", exclude));
        switch (service) {
            case VIDEO -> {
                p.put("spring.data.redis.host", Infra.redisHost());
                p.put("spring.data.redis.port", String.valueOf(Infra.redisPort()));
                p.put("video.cache.prefix", redisPrefix());
                p.put("video.storage.endpoint", Infra.rustfs());
                p.put("video.storage.public-endpoint", Infra.rustfs());
                p.put("video.storage.bucket", bucket());
                p.put("video.playback.edge-base-url", Infra.edge());
                p.put("video.playback.edge-secret", Infra.EDGE_SECRET);
                p.put("video.upload.sweep-every", "500ms");
                p.put("video.internal-token", INTERNAL_TOKEN);
            }
            case PROCESSING -> {
                p.put("processing.temporal.target", Infra.temporal());
                p.put("processing.temporal.task-queue", taskQueue());
                // Longer than any test seam holds a transcode (a held one doesn't heartbeat): only a dead worker's
                // activities are retried.
                p.put("processing.temporal.heartbeat", "10s");
                p.put("processing.storage.endpoint", Infra.rustfs());
                p.put("processing.storage.bucket", bucket());
                p.put("processing.storage.events-target-arn", StorageEvents.TARGET_ARN);
                p.put("processing.storage.events-token", StorageEvents.TOKEN);
                p.put("processing.video-service.url", uri(Service.VIDEO).toString());
                p.put("processing.video-service.token", INTERNAL_TOKEN);
                p.put("processing.media.ffmpeg", Media.FFMPEG);
                p.put("processing.media.ffprobe", Media.FFPROBE);
            }
            case GATEWAY -> p.put("gateway.services.video", uri(Service.VIDEO).toString());
        }
        p.putAll(options.properties.getOrDefault(service, Map.of()));
        return p;
    }

    private String database(Service service) {
        return service.database + "_s" + id;
    }

    /** A fresh database for video-service in this system, owned by its user and closed to every other. */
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
