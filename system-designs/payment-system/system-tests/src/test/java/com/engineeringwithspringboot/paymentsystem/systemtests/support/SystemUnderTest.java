package com.engineeringwithspringboot.paymentsystem.systemtests.support;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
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
 * ({@code spring.config.name}) and its own databases (fresh for each system). Each system also gets its own
 * replication slot and Debezium connector (registered by payment-service), its own change-stream topics, consumer
 * groups and Redis key prefix, and its own merchant keys. Ports are reserved before anything starts, so services can
 * name each other in any order. Options are the services' configuration properties; test seams are beans handed to
 * one service. A service can be stopped and started again (on the same port) mid-test.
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
         * can take one in between; that service then fails to bind, and the whole system starts again on new ports.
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
    private final Map<String, ConfigurableApplicationContext> running = new LinkedHashMap<>();
    private final Map<String, Integer> ports = new LinkedHashMap<>();
    private final MerchantKeys merchant;

    private SystemUnderTest(Builder options) {
        this.options = options;
        for (var service : Service.values()) {
            ports.put(service.name(), freePort());
        }
        this.merchant = MerchantKeys.demo(id);
        createDatabases();
    }

    public int id() {
        return id;
    }

    /** The demo merchant's account: created by payment-service at startup, used by the merchant stand-in. */
    public MerchantKeys merchant() {
        return merchant;
    }

    /**
     * Every service listens on 127.0.0.1 only and is called there, never "localhost": with a wildcard listener,
     * another process on this machine could bind 127.0.0.1 on the same port and answer instead.
     */
    public URI uri(Service service) {
        return URI.create("http://127.0.0.1:" + ports.get(service.name()));
    }

    public <T> T bean(Service service, Class<T> type) {
        return running.get(service.name()).getBean(type);
    }

    /** A superuser connection to one service's database in this system (an operator with psql). */
    public java.sql.Connection connect(Service service) throws SQLException {
        return java.sql.DriverManager.getConnection(Infra.jdbcUrl(database(service)), "postgres", "postgres");
    }

    /** A change-stream topic of this system: {@code payment_intents} or {@code transactions}. */
    public String topic(String table) {
        return topicPrefix() + ".public." + table;
    }

    /** reconciliation-service's consumer group in this system. */
    public String reconciliationGroup() {
        return "reconciliation-s" + id;
    }

    public String slot() {
        return "payments_s" + id;
    }

    public String connector() {
        return "payments-s" + id;
    }

    private String topicPrefix() {
        return "payments.s" + id;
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
        running.put(service.name(), context);
    }

    /** Stops one service, as a crash or a deploy would (its port stays reserved for {@link #start}). */
    public void stop(Service service) {
        var context = running.remove(service.name());
        if (context != null) {
            context.close();
        }
    }

    public void restart(Service service) {
        stop(service);
        start(service);
    }

    /** Stops every service, then removes this system's connector and its replication slot (which would keep WAL). */
    @Override
    public void close() {
        var names = new ArrayList<>(running.keySet());
        for (int i = names.size() - 1; i >= 0; i--) {
            var context = running.remove(names.get(i));
            if (context != null) {
                context.close();
            }
        }
        dropConnector();
    }

    private Map<String, String> properties(Service service) {
        var p = new LinkedHashMap<String, String>();
        p.put("server.port", String.valueOf(ports.get(service.name())));
        p.put("server.address", "127.0.0.1");
        p.put("server.shutdown", "immediate");
        p.put("spring.kafka.bootstrap-servers", Infra.kafka());
        p.put("management.tracing.export.enabled", "false");
        p.put("management.otlp.metrics.export.enabled", "false");
        p.put("logging.level.org.apache.kafka", "WARN");
        // Shared classpath: each context would find the others' auto-configuration. Without a database, no JDBC or
        // Flyway; outside the gateway, no gateway form filter (it rewraps every form POST).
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
            case NETWORK -> {
                p.put("network.lost-response-delay", "8s");     // past card-vault's 3 s and payment-service's 5 s
                p.put("network.hold-max", "30s");
            }
            case VAULT -> p.put("vault.network.url", uri(Service.NETWORK).toString());
            case PAYMENTS -> {
                p.put("payments.vault.url", uri(Service.VAULT).toString());
                p.put("payments.webhooks.url", uri(Service.WEBHOOKS).toString());
                p.put("payments.demo-merchant.id", merchant.id());
                p.put("payments.demo-merchant.name", "Demo Mugs " + id);
                p.put("payments.demo-merchant.publishable-key", merchant.publishableKey());
                p.put("payments.demo-merchant.secret-key", merchant.secretKey());
                p.put("payments.cdc.connect-url", Infra.connectUrl());
                p.put("payments.cdc.connector", connector());
                p.put("payments.cdc.slot", slot());
                p.put("payments.cdc.topic-prefix", topicPrefix());
                p.put("payments.cdc.database-name", database(service));
                p.put("payments.cdc.heartbeat", "500ms");
            }
            case RECONCILIATION -> {
                p.put("reconciliation.topics.intents", topic("payment_intents"));
                p.put("reconciliation.topics.transactions", topic("transactions"));
                p.put("reconciliation.group", reconciliationGroup());
                p.put("reconciliation.network.url", uri(Service.NETWORK).toString());
                p.put("reconciliation.payments.url", uri(Service.PAYMENTS).toString());
                // Test-sized timings: an unknown outcome is asked about after 1 s, then every 0.5 s, doubling.
                p.put("reconciliation.inquiry.delay", "1s");
                p.put("reconciliation.inquiry.backoff", "500ms");
                p.put("reconciliation.inquiry.interval", "200ms");
                p.put("reconciliation.settlement.margin", "1s");
                p.put("reconciliation.settlement.enabled", "false");   // the tests close the day themselves
            }
            case WEBHOOKS -> {
                p.put("webhooks.topic", topic("payment_intents"));
                p.put("webhooks.group", "webhook-service-s" + id);
                p.put("webhooks.allowed-hosts", "127.0.0.1:" + ports.get(Service.MERCHANT.name()));
                p.put("webhooks.delivery.timeout", "2s");
                p.put("webhooks.delivery.backoff", "200ms");
                p.put("webhooks.delivery.max-backoff", "2s");
                p.put("webhooks.delivery.interval", "100ms");
            }
            case GATEWAY -> {
                p.put("gateway.services.payments", uri(Service.PAYMENTS).toString());
                p.put("gateway.services.vault", uri(Service.VAULT).toString());
                p.put("gateway.services.reconciliation", uri(Service.RECONCILIATION).toString());
                p.put("gateway.services.webhooks", uri(Service.WEBHOOKS).toString());
                p.put("gateway.redis.uri", Infra.redis());
                p.put("gateway.redis.prefix", "s" + id + ":");
            }
            case MERCHANT -> {
                p.put("merchant.gateway-url", uri(Service.GATEWAY).toString());
                p.put("merchant.public-gateway-url", uri(Service.GATEWAY).toString());
                p.put("merchant.public-url", uri(Service.MERCHANT).toString());
                p.put("merchant.publishable-key", merchant.publishableKey());
                p.put("merchant.secret-key", merchant.secretKey());
                // The shop authenticates the way the gateway expects.
                p.put("merchant.auth", options.properties.getOrDefault(Service.GATEWAY, Map.of())
                        .getOrDefault("gateway.auth", "signed"));
            }
        }
        p.putAll(options.properties.getOrDefault(service, Map.of()));
        return p;
    }

    private String database(Service service) {
        return service.database + "_s" + id;
    }

    /**
     * A fresh database per service for this system, owned by that service's user and closed to every other; the
     * payments one also open to Debezium's user.
     */
    private void createDatabases() {
        try (var connection = Infra.superuser(); var statement = connection.createStatement()) {
            for (var service : Service.values()) {
                if (service.database != null) {
                    statement.execute("CREATE DATABASE " + database(service) + " OWNER " + service.database);
                    statement.execute("REVOKE CONNECT ON DATABASE " + database(service) + " FROM PUBLIC");
                }
            }
            statement.execute("GRANT CONNECT ON DATABASE " + database(Service.PAYMENTS) + " TO payments_cdc");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private void dropConnector() {
        try {
            HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(Infra.connectUrl() + "/connectors/" + connector()))
                    .timeout(Duration.ofSeconds(10)).DELETE().build(), HttpResponse.BodyHandlers.discarding());
        } catch (IOException | InterruptedException | RuntimeException e) {
            // Connect may be down (episode 6 replaces it); the slot is dropped below either way.
        }
        var deadline = Instant.now().plusSeconds(20);
        while (Instant.now().isBefore(deadline)) {
            try (var connection = Infra.superuser(); var statement = connection.createStatement()) {
                var rs = statement.executeQuery("SELECT active FROM pg_replication_slots WHERE slot_name = '" + slot() + "'");
                if (!rs.next()) {
                    return;
                }
                if (!rs.getBoolean(1)) {
                    statement.execute("SELECT pg_drop_replication_slot('" + slot() + "')");
                    return;
                }
                Thread.sleep(200);
            } catch (SQLException | InterruptedException e) {
                return;
            }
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
