package com.engineeringwithspringboot.realtimeupdates.support;

import com.engineeringwithspringboot.realtimeupdates.RealTimeUpdatesApplication;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.data.redis.autoconfigure.DataRedisConnectionDetails;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Another copy of the app, as if behind the same load balancer: its own JVM objects and memory,
 * the same Postgres and Redis. Episodes 6 and 7 start several.
 */
public final class AppInstance implements AutoCloseable {

    private final ConfigurableApplicationContext context;
    private final URI base;
    private volatile boolean running = true;

    private AppInstance(ConfigurableApplicationContext context) {
        this.context = context;
        this.base = URI.create("http://localhost:" + context.getEnvironment().getRequiredProperty("local.server.port"));
    }

    /**
     * Starts an instance with {@code realtime.fanout = fanout}, on the containers {@code shared} uses.
     * {@code settings} are extra {@code key=value} properties.
     */
    public static AppInstance start(ApplicationContext shared, String fanout, String... settings) {
        var db = shared.getBean(JdbcConnectionDetails.class);
        var redis = shared.getBean(DataRedisConnectionDetails.class).getStandalone();
        var properties = new LinkedHashMap<String, String>(Map.of(
                "spring.datasource.url", db.getJdbcUrl(),
                "spring.datasource.username", db.getUsername(),
                "spring.datasource.password", db.getPassword(),
                // Several instances share one test Postgres (100 connections at most).
                "spring.datasource.hikari.maximum-pool-size", "5",
                "spring.data.redis.host", redis.getHost(),
                "spring.data.redis.port", Integer.toString(redis.getPort()),
                "spring.docker.compose.enabled", "false",
                "server.port", "0",
                "realtime.fanout", fanout));
        for (var setting : settings) {
            var pair = setting.split("=", 2);
            properties.put(pair[0], pair[1]);
        }
        // Command-line arguments outrank application.yaml.
        var args = properties.entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue()).toArray(String[]::new);
        return new AppInstance(new SpringApplicationBuilder(RealTimeUpdatesApplication.class).profiles("test").run(args));
    }

    public URI base() {
        return base;
    }

    public boolean running() {
        return running;
    }

    @Override
    public void close() {
        if (!running) return;
        running = false;
        context.close();
    }
}
