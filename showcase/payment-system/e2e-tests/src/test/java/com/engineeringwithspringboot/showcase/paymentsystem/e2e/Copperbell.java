package com.engineeringwithspringboot.showcase.paymentsystem.e2e;

import com.engineeringwithspringboot.showcase.paymentsystem.gateway.GatewayApplication;
import com.engineeringwithspringboot.showcase.paymentsystem.network.NetworkApplication;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.PaymentsApplication;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.ReconciliationApplication;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.ShopApplication;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.VaultApplication;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.WebhooksApplication;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Duration;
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
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * The whole app in this JVM: compose's infra in Testcontainers (Postgres with compose's init script, Redis, Kafka,
 * Kafka Connect with Debezium), and each service its own Spring context with its own config file, on its own port,
 * configured through the variables compose.yaml sets.
 */
final class Copperbell implements AutoCloseable {

    enum Service {
        NETWORK(NetworkApplication.class, "card-network", "CARDNETWORK"),
        VAULT(VaultApplication.class, "card-vault", "VAULT"),
        PAYMENTS(PaymentsApplication.class, "payment-service", "PAYMENTS"),
        RECONCILIATION(ReconciliationApplication.class, "reconciliation-service", "RECONCILIATION"),
        WEBHOOKS(WebhooksApplication.class, "webhook-service", "WEBHOOKS"),
        GATEWAY(GatewayApplication.class, "gateway", null),
        SHOP(ShopApplication.class, "demo-shop", "SHOP");

        final Class<?> main;
        final String config;
        final String database;

        Service(Class<?> main, String config, String database) {
            this.main = main;
            this.config = config;
            this.database = database;
        }
    }

    static final String PASSWORD = "e2e-password";
    private static final String KEY = "0123456789abcdef0123456789abcdef";

    private final Network network = Network.newNetwork();
    final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withCommand("postgres", "-c", "wal_level=logical")
            .withNetwork(network).withNetworkAliases("postgres")
            .withEnv(Stream.of("PAYMENTS_DB", "VAULT_DB", "RECONCILIATION_DB", "WEBHOOKS_DB", "CARDNETWORK_DB", "SHOP_DB",
                    "PAYMENTS_CDC").collect(Collectors.toMap(name -> name + "_PASSWORD", name -> PASSWORD)))
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sh"), 0755),
                    "/docker-entrypoint-initdb.d/init.sh");
    final KafkaContainer kafka = new KafkaContainer("apache/kafka:4.4.0").withNetwork(network).withListener("kafka:19092");
    private final GenericContainer<?> redis = new GenericContainer<>("redis:8.12.1-alpine").withExposedPorts(6379)
            .withCommand("redis-server", "--requirepass", PASSWORD, "--maxmemory-policy", "noeviction");
    private final GenericContainer<?> connect = new GenericContainer<>("quay.io/debezium/connect:3.7.1.Final")
            .withNetwork(network).withExposedPorts(8083).dependsOn(kafka, postgres)
            .withEnv(Map.ofEntries(
                    Map.entry("BOOTSTRAP_SERVERS", "kafka:19092"), Map.entry("GROUP_ID", "payment-system"),
                    Map.entry("CONFIG_STORAGE_TOPIC", "connect_configs"), Map.entry("OFFSET_STORAGE_TOPIC", "connect_offsets"),
                    Map.entry("STATUS_STORAGE_TOPIC", "connect_statuses"), Map.entry("OFFSET_FLUSH_INTERVAL_MS", "1000"),
                    Map.entry("HEAP_OPTS", "-Xms256m -Xmx384m"), Map.entry("PAYMENTS_CDC_PASSWORD", PASSWORD),
                    Map.entry("CONNECT_CONFIG_PROVIDERS", "env"),
                    Map.entry("CONNECT_CONFIG_PROVIDERS_ENV_CLASS", "org.apache.kafka.common.config.provider.EnvVarConfigProvider"),
                    Map.entry("CONNECT_CONFIG_PROVIDERS_ENV_PARAM_ALLOWLIST_PATTERN", "PAYMENTS_CDC_PASSWORD"),
                    Map.entry("CONNECT_PLUGIN_PATH", "/tmp/plugins")))
            .withCreateContainerCmdModifier(command -> command.withEntrypoint("bash", "-c",
                    "mkdir -p /tmp/plugins && ln -sfn /kafka/connect/debezium-connector-postgres /tmp/plugins/ && exec /docker-entrypoint.sh start"))
            .waitingFor(Wait.forHttp("/connectors").forPort(8083).forStatusCode(200).withStartupTimeout(Duration.ofMinutes(3)));

    private final Map<Service, Integer> ports = new EnumMap<>(Service.class);
    private final Map<Service, Integer> managementPorts = new EnumMap<>(Service.class);
    private final Map<Integer, ServerSocket> reserved = new HashMap<>();
    private final List<ConfigurableApplicationContext> running = new ArrayList<>();

    Copperbell start() {
        for (var service : Service.values()) {
            ports.put(service, reserve());
            managementPorts.put(service, reserve());
        }
        Startables.deepStart(postgres, redis, kafka, connect).join();
        for (var service : Service.values()) {
            var arguments = new ArrayList<String>();
            release(ports.get(service));
            release(managementPorts.get(service));
            environment(service).forEach((name, value) -> arguments.add("--" + name + "=" + value));
            running.add(new SpringApplicationBuilder(service.main)
                    .properties("spring.config.name=" + service.config)
                    .run(arguments.toArray(String[]::new)));
        }
        return this;
    }

    String url(Service service) {
        return "http://127.0.0.1:" + ports.get(service);
    }

    private String managementUrl(Service service) {
        return "http://127.0.0.1:" + managementPorts.get(service);
    }

    private Map<String, String> environment(Service service) {
        var env = new HashMap<String, String>();
        for (var link : List.of("GATEWAY_TO_PAYMENTS", "GATEWAY_TO_VAULT", "GATEWAY_TO_RECONCILIATION", "GATEWAY_TO_WEBHOOKS",
                "GATEWAY_TO_NETWORK", "GATEWAY_TO_SHOP", "PAYMENTS_TO_VAULT", "VAULT_TO_NETWORK", "RECONCILIATION_TO_PAYMENTS",
                "RECONCILIATION_TO_NETWORK")) {
            env.put(link + "_TOKEN", "token-" + link.toLowerCase());
        }
        env.put("PORT", String.valueOf(ports.get(service)));
        env.put("server.address", "127.0.0.1");
        env.put("MANAGEMENT_PORT", String.valueOf(managementPorts.get(service)));
        env.put("management.tracing.export.enabled", "false");
        env.put("LOG_FORMAT", "");
        env.put("logging.level.org.apache.kafka", "WARN");
        env.put("KAFKA_BOOTSTRAP_SERVERS", kafka.getBootstrapServers());
        env.put("PAYMENTS_URL", url(Service.PAYMENTS));
        env.put("VAULT_URL", url(Service.VAULT));
        env.put("RECONCILIATION_URL", url(Service.RECONCILIATION));
        env.put("WEBHOOKS_URL", url(Service.WEBHOOKS));
        env.put("CARD_NETWORK_URL", url(Service.NETWORK));
        env.put("SHOP_SECRET_KEY", KEY);
        env.put("spring.autoconfigure.exclude", notItsOwn(service));
        if (service.database != null) {
            env.put(service.database + "_DB_URL", "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432)
                    + "/" + service.database.toLowerCase());
            env.put(service.database + "_DB_PASSWORD", PASSWORD);
        }
        switch (service) {
            case VAULT -> {
                env.put("VAULT_DATA_KEY", KEY);
                env.put("VAULT_SHOP_ORIGINS", url(Service.SHOP));
            }
            case PAYMENTS -> {
                env.put("PAYMENTS_SECRETS_KEY", KEY);
                env.put("PAYMENTS_SEED_DEMO_MERCHANTS", "true");
                env.put("CONNECT_URL", "http://" + connect.getHost() + ":" + connect.getMappedPort(8083));
            }
            case WEBHOOKS -> {
                env.put("WEBHOOKS_SECRETS_KEY", KEY);
                env.put("WEBHOOKS_ALLOWED_HOSTS", "127.0.0.1:" + ports.get(Service.SHOP));
            }
            case GATEWAY -> {
                env.put("REDIS_HOST", redis.getHost());
                env.put("REDIS_PORT", String.valueOf(redis.getMappedPort(6379)));
                env.put("REDIS_PASSWORD", PASSWORD);
                env.put("SESSION_COOKIE_SECURE", "false");
                env.put("DEMO_NETWORK_URL", url(Service.NETWORK));
                env.put("DEMO_SHOP_URL", url(Service.SHOP));
                env.put("PAYMENTS_HEALTH_URL", managementUrl(Service.PAYMENTS));
                env.put("VAULT_HEALTH_URL", managementUrl(Service.VAULT));
                env.put("RECONCILIATION_HEALTH_URL", managementUrl(Service.RECONCILIATION));
                env.put("WEBHOOKS_HEALTH_URL", managementUrl(Service.WEBHOOKS));
                env.put("DEMO_NETWORK_HEALTH_URL", managementUrl(Service.NETWORK));
                env.put("DEMO_SHOP_HEALTH_URL", managementUrl(Service.SHOP));
                for (var user : List.of("DEMO", "OTHER", "OPERATOR")) {
                    env.put("DASHBOARD_" + user + "_PASSWORD", PASSWORD);
                }
            }
            case SHOP -> {
                env.put("COPPERBELL_URL", url(Service.GATEWAY));
                env.put("COPPERBELL_PUBLIC_URL", url(Service.GATEWAY));
                env.put("SHOP_WEBHOOK_URL", url(Service.SHOP) + "/webhooks");
            }
            default -> { }
        }
        return env;
    }

    /**
     * One classpath for all: the gateway would find the services' databases and Kafka on it, and every service the
     * gateway's sign-in, sessions and routing. In their own jars they don't, so that auto-configuration is left out.
     */
    private static String notItsOwn(Service service) {
        var foreign = service == Service.GATEWAY
                ? List.of("org.springframework.boot.jdbc.", "org.springframework.boot.flyway.", "org.springframework.boot.kafka.")
                : List.of("org.springframework.boot.security.", "org.springframework.boot.session.",
                        "org.springframework.boot.data.redis.", "org.springframework.cloud.");
        return ImportCandidates.load(AutoConfiguration.class, Copperbell.class.getClassLoader()).getCandidates().stream()
                .filter(name -> foreign.stream().anyMatch(name::startsWith))
                .collect(Collectors.joining(","));
    }

    /** Held until its service starts: the containers take half a minute, and a free port doesn't stay free that long. */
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
        Stream.of(connect, kafka, redis, postgres).parallel().forEach(GenericContainer::stop);
        network.close();
    }
}
