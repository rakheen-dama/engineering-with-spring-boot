package com.engineeringwithspringboot.showcase.digitalwallet.e2e;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.FundingApplication;
import com.engineeringwithspringboot.showcase.digitalwallet.gateway.GatewayApplication;
import com.engineeringwithspringboot.showcase.digitalwallet.notification.NotificationApplication;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.OutsideWorldApplication;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.WalletApplication;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * The whole app in this JVM: compose's Postgres (with its init script) and Kafka in Testcontainers, and each service its
 * own Spring context with its own config file, on its own ports, configured through the variables compose.yaml sets.
 */
final class Pennywell implements AutoCloseable {

    enum Service {
        OUTSIDE(OutsideWorldApplication.class, "outside-world"),
        WALLET(WalletApplication.class, "wallet-service"),
        FUNDING(FundingApplication.class, "funding-service"),
        NOTIFICATION(NotificationApplication.class, "notification-service"),
        GATEWAY(GatewayApplication.class, "gateway");

        final Class<?> main;
        final String config;

        Service(Class<?> main, String config) {
            this.main = main;
            this.config = config;
        }
    }

    private static final String PASSWORD = "e2e-password";
    private static final List<String> TOKENS = List.of("GATEWAY_TO_WALLET", "GATEWAY_TO_FUNDING", "GATEWAY_TO_NOTIFICATION",
            "GATEWAY_TO_OUTSIDE", "FUNDING_TO_WALLET", "FUNDING_TO_NETWORK");

    private final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withEnv(Stream.of("WALLET_OWNER", "WALLET", "FUNDING", "NOTIFICATION", "OUTSIDE")
                    .collect(Collectors.toMap(user -> user + "_DB_PASSWORD", user -> PASSWORD)))
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sh"), 0755),
                    "/docker-entrypoint-initdb.d/init.sh");
    private final KafkaContainer kafka = new KafkaContainer("apache/kafka:4.4.0");

    private final Map<Service, Integer> ports = new EnumMap<>(Service.class);
    private final Map<Service, Integer> managementPorts = new EnumMap<>(Service.class);
    private final Map<Integer, ServerSocket> reserved = new HashMap<>();
    private final List<ConfigurableApplicationContext> running = new ArrayList<>();

    Pennywell start() {
        for (var service : Service.values()) {
            ports.put(service, reserve());
            managementPorts.put(service, reserve());
        }
        Startables.deepStart(postgres, kafka).join();
        for (var service : Service.values()) {
            release(ports.get(service));
            release(managementPorts.get(service));
            running.add(new SpringApplicationBuilder(service.main)
                    .properties("spring.config.name=" + service.config)
                    .run(environment(service).entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue())
                            .toArray(String[]::new)));
        }
        return this;
    }

    /** The one address people and the network know. */
    String url() {
        return url(Service.GATEWAY);
    }

    private String url(Service service) {
        return "http://127.0.0.1:" + ports.get(service);
    }

    private String healthUrl(Service service) {
        return "http://127.0.0.1:" + managementPorts.get(service);
    }

    private Map<String, String> environment(Service service) {
        var env = new HashMap<String, String>();
        TOKENS.forEach(link -> env.put(link + "_TOKEN", "token-" + link.toLowerCase()));
        env.put("PORT", String.valueOf(ports.get(service)));
        env.put("MANAGEMENT_PORT", String.valueOf(managementPorts.get(service)));
        env.put("server.address", "127.0.0.1");
        env.put("management.tracing.export.enabled", "false");
        env.put("LOG_FORMAT", "");
        env.put("logging.level.org.apache.kafka", "WARN");
        env.put("spring.autoconfigure.exclude", notItsOwn(service));
        env.put("KAFKA_BOOTSTRAP_SERVERS", kafka.getBootstrapServers());
        env.put("NETWORK_WEBHOOK_SECRET", "e2e-webhook-secret");
        for (var database : List.of("WALLET", "FUNDING", "NOTIFICATION", "OUTSIDE")) {
            env.put(database + "_DB_URL", "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/"
                    + database.toLowerCase());
            env.put(database + "_DB_PASSWORD", PASSWORD);
        }
        env.put("WALLET_OWNER_DB_PASSWORD", PASSWORD);
        env.put("WALLET_URL", url(Service.WALLET));
        env.put("FUNDING_URL", url(Service.FUNDING));
        env.put("NOTIFICATION_URL", url(Service.NOTIFICATION));
        env.put("PAYMENT_NETWORK_URL", url(Service.OUTSIDE));
        env.put("PENNYWELL_URL", url());
        env.put("PENNYWELL_WEBHOOK_URL", url() + "/webhooks/payments");
        env.put("DEMO_OUTSIDE_URL", url(Service.OUTSIDE));
        env.put("DEMO_ACCOUNT_SWITCHER", "true");
        env.put("WALLET_HEALTH_URL", healthUrl(Service.WALLET));
        env.put("FUNDING_HEALTH_URL", healthUrl(Service.FUNDING));
        env.put("NOTIFICATION_HEALTH_URL", healthUrl(Service.NOTIFICATION));
        env.put("DEMO_OUTSIDE_HEALTH_URL", healthUrl(Service.OUTSIDE));
        return env;
    }

    /**
     * One classpath for all: the gateway would find the services' databases and Kafka on it, and every service the
     * gateway's routing. In their own jars they don't, so that auto-configuration is left out.
     */
    private static String notItsOwn(Service service) {
        var foreign = switch (service) {
            case GATEWAY -> List.of("org.springframework.boot.jdbc.", "org.springframework.boot.flyway.",
                    "org.springframework.boot.kafka.");
            case WALLET, NOTIFICATION -> List.of("org.springframework.cloud.");
            case FUNDING, OUTSIDE -> List.of("org.springframework.cloud.", "org.springframework.boot.kafka.");
        };
        return ImportCandidates.load(AutoConfiguration.class, Pennywell.class.getClassLoader()).getCandidates().stream()
                .filter(name -> foreign.stream().anyMatch(name::startsWith)).collect(Collectors.joining(","));
    }

    /** Held until its service starts: the containers take a while, and a free port doesn't stay free that long. */
    private int reserve() {
        try {
            var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
            reserved.put(socket.getLocalPort(), socket);
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void release(int port) {
        try {
            reserved.remove(port).close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void close() {
        running.reversed().forEach(ConfigurableApplicationContext::close);
        Stream.of(kafka, postgres).parallel().forEach(GenericContainer::stop);
    }
}
