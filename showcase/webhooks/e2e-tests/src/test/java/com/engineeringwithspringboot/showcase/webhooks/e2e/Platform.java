package com.engineeringwithspringboot.showcase.webhooks.e2e;

import com.engineeringwithspringboot.showcase.webhooks.delivery.DeliveryApplication;
import com.engineeringwithspringboot.showcase.webhooks.gateway.GatewayApplication;
import com.engineeringwithspringboot.showcase.webhooks.merchant.Hooks;
import com.engineeringwithspringboot.showcase.webhooks.merchant.MerchantApplication;
import com.engineeringwithspringboot.showcase.webhooks.orders.OrdersApplication;
import com.engineeringwithspringboot.showcase.webhooks.subscriptions.SubscriptionsApplication;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * The whole app in this JVM: Postgres (compose's init script: a database and a user per service) and Kafka in
 * Testcontainers, and each service its own Spring context with its own config file, on its own port. A service can
 * be stopped and started again on the same port, as `docker stop` / `docker start` would.
 */
final class Platform implements AutoCloseable {

    enum Service {
        MERCHANT(MerchantApplication.class, "merchant-app", "merchant"),
        ORDERS(OrdersApplication.class, "orders-service", "orders"),
        SUBSCRIPTIONS(SubscriptionsApplication.class, "subscription-service", "subscriptions"),
        DELIVERY(DeliveryApplication.class, "delivery-service", "delivery"),
        GATEWAY(GatewayApplication.class, "gateway", null);

        final Class<?> main;
        final String config;
        final String database;

        Service(Class<?> main, String config, String database) {
            this.main = main;
            this.config = config;
            this.database = database;
        }
    }

    private static final String PASSWORD = "e2e-password";

    final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withEnv("ORDERS_DB_PASSWORD", PASSWORD).withEnv("SUBSCRIPTIONS_DB_PASSWORD", PASSWORD)
            .withEnv("DELIVERY_DB_PASSWORD", PASSWORD).withEnv("MERCHANT_DB_PASSWORD", PASSWORD)
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sh"), 0755),
                    "/docker-entrypoint-initdb.d/init.sh");
    final KafkaContainer kafka = new KafkaContainer("apache/kafka:4.4.0");

    private final Map<Service, ConfigurableApplicationContext> running = new EnumMap<>(Service.class);
    private final Map<Service, Integer> ports = new EnumMap<>(Service.class);
    private final Map<Service, Integer> managementPorts = new EnumMap<>(Service.class);

    Platform start() {
        for (var service : Service.values()) {
            ports.put(service, freePort());
            managementPorts.put(service, freePort());
        }
        Startables.deepStart(postgres, kafka).join();
        for (var service : Service.values()) {
            start(service);
        }
        return this;
    }

    String url(Service service) {
        return "http://127.0.0.1:" + ports.get(service);
    }

    String kafkaBootstrapServers() {
        return kafka.getBootstrapServers();
    }

    /** Where a service's actuator is: its own port, as in every environment. */
    String managementUrl(Service service) {
        return "http://127.0.0.1:" + managementPorts.get(service);
    }

    void start(Service service) {
        var args = new ArrayList<String>();
        properties(service).forEach((k, v) -> args.add("--" + k + "=" + v));
        var context = new SpringApplicationBuilder(service.main)
                .properties("spring.config.name=" + service.config)
                .run(args.toArray(String[]::new));
        running.put(service, context);
    }

    private static int freePort() {
        try (var socket = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    void stop(Service service) {
        var context = running.remove(service);
        if (context != null) {
            context.close();
        }
    }

    @Override
    public void close() {
        if (running.containsKey(Service.MERCHANT)) {
            running.get(Service.MERCHANT).getBean(Hooks.class).releaseAll();
        }
        var all = Service.values();
        for (int i = all.length - 1; i >= 0; i--) {
            stop(all[i]);
        }
        kafka.stop();
        postgres.stop();
    }

    private Map<String, String> properties(Service service) {
        var p = new LinkedHashMap<String, String>();
        p.put("server.port", String.valueOf(ports.get(service)));
        p.put("server.address", "127.0.0.1");
        p.put("management.tracing.export.enabled", "false");
        p.put("management.server.port", String.valueOf(managementPorts.get(service)));
        p.put("logging.structured.format.console", "");
        p.put("logging.level.org.apache.kafka", "WARN");
        p.put("spring.kafka.bootstrap-servers", kafka.getBootstrapServers());
        if (service.database != null) {
            p.put("spring.datasource.url", "jdbc:postgresql://" + postgres.getHost() + ":"
                    + postgres.getMappedPort(5432) + "/" + service.database);
            p.put("spring.datasource.username", service.database);
            p.put("spring.datasource.password", PASSWORD);
            p.put("spring.datasource.hikari.maximum-pool-size", "5");
        }
        switch (service) {
            case MERCHANT -> p.put("merchant.public-base-url", url(Service.MERCHANT));
            case SUBSCRIPTIONS -> p.put("subscriptions.egress-allowed-hosts", "127.0.0.1");
            case DELIVERY -> {
                p.put("delivery.egress-allowed-hosts", "127.0.0.1");
                p.put("delivery.timeout", "2s");
                p.put("delivery.lease", "6s");
                p.put("delivery.max-attempts", "8");
                p.put("delivery.retry-base", "200ms");
                p.put("delivery.retry-cap", "1s");
                p.put("delivery.breaker-cooldown", "2s");
                p.put("delivery.poll-interval-ms", "20");
            }
            case GATEWAY -> {
                // One classpath: the gateway would otherwise find the services' JDBC and Flyway on it.
                p.put("spring.autoconfigure.exclude",
                        "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,"
                                + "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration");
                p.put("gateway.services.orders", url(Service.ORDERS));
                p.put("gateway.services.subscriptions", url(Service.SUBSCRIPTIONS));
                p.put("gateway.services.delivery", url(Service.DELIVERY));
                p.put("gateway.services.demo-merchant", url(Service.MERCHANT));
                p.put("gateway.health.orders", managementUrl(Service.ORDERS));
                p.put("gateway.health.subscriptions", managementUrl(Service.SUBSCRIPTIONS));
                p.put("gateway.health.delivery", managementUrl(Service.DELIVERY));
                p.put("gateway.health.demo-merchant", managementUrl(Service.MERCHANT));
            }
            default -> { }
        }
        return p;
    }
}
