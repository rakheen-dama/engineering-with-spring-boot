package com.engineeringwithspringboot.webhooks.systemtests.support;

import com.engineeringwithspringboot.webhooks.receiver.Hooks;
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
 * ({@code spring.config.name}), its own databases (fresh for each system) and the system's own topics. Options are
 * the services' configuration properties; test seams are beans handed to one service. A service can be stopped
 * and started again (on the same port) mid-test.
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

        public SystemUnderTest start() {
            var system = new SystemUnderTest(this);
            try {
                for (var service : Service.values()) {
                    system.start(service);
                }
            } catch (RuntimeException e) {
                system.close();
                throw e;
            }
            return system;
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
        createDatabases();
    }

    public URI uri(Service service) {
        var port = ports.get(service);
        if (port == null) {
            throw new IllegalStateException(service + " has not started");
        }
        return URI.create("http://127.0.0.1:" + port);
    }

    public <T> T bean(Service service, Class<T> type) {
        return running.get(service).getBean(type);
    }

    /** Starts (or starts again, on the port it had) one service. */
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
        ports.put(service, Integer.parseInt(context.getEnvironment().getRequiredProperty("local.server.port")));
    }

    /** Stops one service, as a crash or a deploy would (its port stays reserved for {@link #start}). */
    public void stop(Service service) {
        var context = running.remove(service);
        if (context != null) {
            context.close();
        }
    }

    public void restart(Service service) {
        stop(service);
        start(service);
    }

    @Override
    public void close() {
        if (running.containsKey(Service.RECEIVER)) {
            running.get(Service.RECEIVER).getBean(Hooks.class).releaseAll();
        }
        var order = Service.values();
        for (int i = order.length - 1; i >= 0; i--) {
            stop(order[i]);
        }
    }

    private Map<String, String> properties(Service service) {
        var p = new LinkedHashMap<String, String>();
        p.put("server.port", String.valueOf(ports.getOrDefault(service, 0)));
        // Loopback only, and called there (uri), never "localhost": with a wildcard listener, another process on this
        // machine can bind 127.0.0.1 on the same port and answer instead. The news-aggregator design's tests once got
        // a 503 "Proxy key is incorrect" that way; it may be what answered NoDedupeTest's unexplained 404.
        p.put("server.address", "127.0.0.1");
        p.put("spring.kafka.bootstrap-servers", Infra.kafka());
        p.put("management.tracing.export.enabled", "false");
        p.put("management.otlp.metrics.export.enabled", "false");
        p.put("logging.level.org.apache.kafka", "WARN");
        if (service.database != null) {
            p.put("spring.datasource.url", Infra.jdbcUrl(database(service)));
            p.put("spring.datasource.hikari.maximum-pool-size", service == Service.DELIVERY ? "20" : "5");
        }
        switch (service) {
            case ORDERS -> p.put("orders.topic", topic("orders.events"));
            case SUBSCRIPTIONS -> {
                p.put("subscriptions.topic", topic("webhook.subscriptions"));
                p.put("subscriptions.allowed-hosts", "localhost,127.0.0.1");   // the receiver runs on this machine
            }
            case DELIVERY -> {
                p.put("delivery.topics.orders", topic("orders.events"));
                p.put("delivery.topics.subscriptions", topic("webhook.subscriptions"));
                p.put("delivery.groups.events", "delivery-service-" + id);
                p.put("delivery.groups.replica", "delivery-service-replica-" + id);
                p.put("delivery.subscription-service-url", uri(Service.SUBSCRIPTIONS).toString());
                p.put("delivery.allowed-hosts", "localhost,127.0.0.1");
                // Test-sized timings; an episode's options may override them.
                p.put("delivery.timeout", "2s");
                p.put("delivery.lease", "6s");
                p.put("delivery.retry-base", "200ms");
                p.put("delivery.retry-cap", "2s");
                p.put("delivery.poll-interval-ms", "20");
                p.put("delivery.breaker-cooldown", "2s");
            }
            case GATEWAY -> {
                // Shared classpath: the gateway would otherwise find the services' JDBC and Flyway on it.
                p.put("spring.autoconfigure.exclude",
                        "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,"
                                + "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration");
                p.put("gateway.services.orders", uri(Service.ORDERS).toString());
                p.put("gateway.services.subscriptions", uri(Service.SUBSCRIPTIONS).toString());
                p.put("gateway.services.delivery", uri(Service.DELIVERY).toString());
            }
            default -> { }
        }
        p.putAll(options.properties.getOrDefault(service, Map.of()));
        return p;
    }

    private String topic(String name) {
        return name + ".s" + id;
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
}
