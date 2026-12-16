package com.engineeringwithspringboot.digitalwallet.systemtests.support;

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
 * ({@code spring.config.name}) and its own databases (fresh for each system; the wallet's shards too). Each system
 * has its own Kafka topic and consumer group. Ports are reserved before anything starts, so services can name each
 * other in any order. Options are the services' configuration properties; test seams are beans handed to services.
 * A service can be stopped and started again (on the same port) mid-test.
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

        /** Starts every service; a port taken by another process in between means a fresh start on new ports. */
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
    }

    /** Every service listens on 127.0.0.1 only and is called there. */
    public URI uri(Service service) {
        return URI.create("http://127.0.0.1:" + ports.get(service.name()));
    }

    public <T> T bean(Service service, Class<T> type) {
        return running.get(service.name()).getBean(type);
    }

    /** This system's database of {@code service} ({@code wallet_s3}); the wallet's shard n is {@code wallet_s3_shard_n}. */
    public String database(Service service) {
        return service.database + "_s" + id;
    }

    public String walletShard(int n) {
        return n == 0 ? database(Service.WALLET) : database(Service.WALLET) + "_shard_" + n;
    }

    public int shards() {
        return Integer.parseInt(options.properties.getOrDefault(Service.WALLET, Map.of()).getOrDefault("wallet.shards", "1"));
    }

    /** A superuser connection to one of this system's databases (an operator with psql). */
    public java.sql.Connection connect(String database) throws SQLException {
        return Infra.superuser(database);
    }

    /** A superuser connection to the replica's copy of one of this system's databases (episode 11). */
    public java.sql.Connection connectReplica(String database) throws SQLException {
        return Infra.replicaSuperuser(database);
    }

    public String topic() {
        return "wallet.transactions.s" + id;
    }

    public String notificationGroup() {
        return "notification-s" + id;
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

    /** Stops every service (last started first), then rolls back what episode 12's two-phase option left prepared. */
    @Override
    public void close() {
        var names = new ArrayList<>(running.keySet());
        for (int i = names.size() - 1; i >= 0; i--) {
            var context = running.remove(names.get(i));
            if (context != null) {
                context.close();
            }
        }
        for (int n = 0; n < shards(); n++) {
            try (var connection = Infra.superuser(walletShard(n)); var statement = connection.createStatement()) {
                var prepared = new ArrayList<String>();
                var rs = statement.executeQuery("SELECT gid FROM pg_prepared_xacts WHERE database = current_database()");
                while (rs.next()) {
                    prepared.add(rs.getString(1));
                }
                for (var gid : prepared) {
                    statement.execute("ROLLBACK PREPARED '" + gid + "'");
                }
            } catch (SQLException e) {
                // nothing to clean up
            }
        }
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
        // Flyway; outside the gateway, no gateway form filter.
        var exclude = new ArrayList<String>();
        if (service.database != null) {
            p.put("spring.datasource.url", Infra.jdbcUrl(database(service)));
            p.put("spring.datasource.username", service.database);
            p.put("spring.datasource.password", service.database);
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
                p.put("network.webhook-url", uri(Service.GATEWAY) + "/webhooks/payments");
                p.put("network.settle-delay", "200ms");
                p.put("network.lost-reply-delay", "5s");          // past funding-service's 2 s
                p.put("network.webhook-backoff", "100ms");
                p.put("network.webhook-max-backoff", "1s");
                p.put("network.webhook-attempts", "20");
            }
            case NOTIFICATION -> {
                p.put("notification.topic", topic());
                p.put("notification.group", notificationGroup());
            }
            case WALLET -> {
                p.put("wallet.topic", topic());
                p.put("wallet.notification-service.url", uri(Service.NOTIFICATION).toString());
                p.put("wallet.relay-interval", "50ms");
                p.put("wallet.apply-interval", "100ms");
                if (Infra.replicaRunning()) {
                    p.put("wallet.replica.url", Infra.replicaJdbcUrl(database(service)));
                }
            }
            case FUNDING -> {
                p.put("funding.wallet.url", uri(Service.WALLET).toString());
                p.put("funding.network.url", uri(Service.NETWORK).toString());
                p.put("funding.reconcile-after", "1s");
                p.put("funding.reconcile-interval", "200ms");
            }
            case GATEWAY -> {
                p.put("gateway.services.wallet", uri(Service.WALLET).toString());
                p.put("gateway.services.funding", uri(Service.FUNDING).toString());
                p.put("gateway.services.notification", uri(Service.NOTIFICATION).toString());
            }
        }
        p.putAll(options.properties.getOrDefault(service, Map.of()));
        return p;
    }

    /** Fresh databases for this system, each owned by its service's user and closed to every other. */
    private void createDatabases() {
        try (var connection = Infra.superuser(); var statement = connection.createStatement()) {
            for (var service : Service.values()) {
                if (service.database != null) {
                    create(statement, database(service), service.database);
                }
            }
            for (int n = 1; n < shards(); n++) {
                create(statement, walletShard(n), "wallet");
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void create(java.sql.Statement statement, String database, String owner) throws SQLException {
        statement.execute("CREATE DATABASE " + database + " OWNER " + owner);
        statement.execute("REVOKE CONNECT ON DATABASE " + database + " FROM PUBLIC");
    }

    private static int freePort() {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
