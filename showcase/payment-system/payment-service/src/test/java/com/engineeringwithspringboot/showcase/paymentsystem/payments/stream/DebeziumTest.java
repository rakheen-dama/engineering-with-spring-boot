package com.engineeringwithspringboot.showcase.paymentsystem.payments.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Postgres;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.VaultStub;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The real thing, with compose.yaml's images and settings: Postgres's WAL through Debezium into Kafka. */
class DebeziumTest {

    private static final JsonMapper JSON = new JsonMapper();

    @Test
    void everyCommittedChangeArrivesWhoeverMadeIt() throws Exception {
        int connectPort = freePort();
        try (var network = Network.newNetwork();
             var postgres = Postgres.container().withNetwork(network).withNetworkAliases("postgres");
             var kafka = new KafkaContainer("apache/kafka:4.4.0").withNetwork(network).withListener("kafka:19092");
             var connect = connect(network, connectPort)) {
            Startables.deepStart(postgres, kafka).join();

            try (var service = Service.start(Postgres.url(postgres, "payments"), "http://localhost:" + connectPort,
                    new VaultStub().url(), "--PAYMENTS_CREATE_TOPICS=true", "--KAFKA_BOOTSTRAP_SERVERS=" + kafka.getBootstrapServers(),
                    "--payments.change-stream.heartbeat=1s");
                 var changes = new KafkaConsumer<String, String>(Map.of("bootstrap.servers", kafka.getBootstrapServers(),
                         "group.id", "test", "auto.offset.reset", "earliest", "metadata.max.age.ms", "500"),
                         new StringDeserializer(), new StringDeserializer());
                 var admin = DriverManager.getConnection(Postgres.url(postgres, "payments"), "postgres", "postgres")) {
                changes.subscribe(List.of("payments.public.payment_intents", "payments.public.transactions"));
                assertThat(service.ready()).as("no Kafka Connect yet").isFalse();

                connect.start();
                await().atMost(Duration.ofSeconds(90)).until(service::ready);
                await().until(() -> "streaming".equals(service.changeStream().get("/state")));
                assertThat(service.changeStream().get("/facts/0/text")).startsWith("change stream running: ");

                var payment = service.api.newPayment("m_demo");
                service.api.charge("m_demo", payment, "tok_0123456789abcdefABCDEFgh", null);
                var paid = read(changes, payment, 5);
                assertThat(paid).extracting(DebeziumTest::summary).containsExactly(
                        "c payment_intents requires_payment_method", "u payment_intents processing", "c transactions pending",
                        "u transactions succeeded", "u payment_intents succeeded");
                assertColumns(paid.get(1), "change-intent-created.json");
                assertColumns(paid.get(3), "change-transaction-succeeded.json");
                assertThat(paid.get(3).at("/before/status").asString()).as("the whole row before").isEqualTo("pending");

                var canceled = service.api.newPayment("m_demo");
                try (var statement = admin.createStatement()) {       // an operator in psql
                    statement.executeUpdate("UPDATE payment_intents SET status = 'canceled' WHERE id = '" + canceled + "'");
                }
                assertThat(read(changes, canceled, 2)).extracting(DebeziumTest::summary)
                        .endsWith("u payment_intents canceled");

                assertThat(connectorConfig(connectPort)).contains("env:PAYMENTS_CDC_PASSWORD").doesNotContain(Postgres.PASSWORD);

                // Payments are quiet while another service writes: the slot must let go of its WAL all the same.
                try (var other = DriverManager.getConnection(Postgres.url(postgres, "reconciliation"), "reconciliation", Postgres.PASSWORD);
                     var statement = other.createStatement()) {
                    statement.execute("CREATE TABLE filler AS SELECT repeat('x', 1000) AS pad FROM generate_series(1, 8000)");
                }
                await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                        assertThat(service.changeStream().json().path("waitingBytes").asLong()).isLessThan(1_000_000));
                assertThat(changes.listTopics().keySet()).noneMatch(topic -> topic.contains("cdc_heartbeat"));
                assertThat(changes.partitionsFor("payments.public.transactions")).hasSize(3);

                connect.stop();
                await().atMost(Duration.ofSeconds(20)).until(() -> "down".equals(service.changeStream().get("/state")));
                assertThat(service.ready()).isTrue();
                assertThat(service.api.newPayment("m_demo")).startsWith("pi_");
            }
        }
    }

    /** As in compose.yaml: one plugin, and the password only in its environment. */
    private static GenericContainer<?> connect(Network network, int port) {
        var connect = new GenericContainer<>("quay.io/debezium/connect:3.7.1.Final").withNetwork(network)
                .withEnv(Map.ofEntries(
                        Map.entry("BOOTSTRAP_SERVERS", "kafka:19092"), Map.entry("GROUP_ID", "payment-system"),
                        Map.entry("CONFIG_STORAGE_TOPIC", "connect_configs"), Map.entry("OFFSET_STORAGE_TOPIC", "connect_offsets"),
                        Map.entry("STATUS_STORAGE_TOPIC", "connect_statuses"), Map.entry("OFFSET_FLUSH_INTERVAL_MS", "1000"),
                        Map.entry("HEAP_OPTS", "-Xms256m -Xmx384m"), Map.entry("PAYMENTS_CDC_PASSWORD", Postgres.PASSWORD),
                        Map.entry("CONNECT_CONFIG_PROVIDERS", "env"),
                        Map.entry("CONNECT_CONFIG_PROVIDERS_ENV_CLASS", "org.apache.kafka.common.config.provider.EnvVarConfigProvider"),
                        Map.entry("CONNECT_CONFIG_PROVIDERS_ENV_PARAM_ALLOWLIST_PATTERN", "PAYMENTS_CDC_PASSWORD"),
                        Map.entry("CONNECT_PLUGIN_PATH", "/tmp/plugins")))
                .withCreateContainerCmdModifier(command -> command.withEntrypoint("bash", "-c",
                        "mkdir -p /tmp/plugins && ln -sfn /kafka/connect/debezium-connector-postgres /tmp/plugins/ && exec /docker-entrypoint.sh start"))
                .waitingFor(Wait.forHttp("/connectors").forPort(8083).forStatusCode(200).withStartupTimeout(Duration.ofMinutes(3)))
                .withExposedPorts(8083);
        connect.setPortBindings(List.of(port + ":8083"));          // known before it starts: the service starts first
        return connect;
    }

    /** The payment's changes in WAL order, once there are {@code expected}, and no more after another second. */
    private static List<JsonNode> read(KafkaConsumer<String, String> consumer, String payment, int expected) {
        var found = new ArrayList<JsonNode>();
        var deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (found.size() < expected && System.nanoTime() < deadline) {
            poll(consumer, payment, found, Duration.ofMillis(500));
        }
        poll(consumer, payment, found, Duration.ofSeconds(1));
        assertThat(found).hasSize(expected);
        found.sort(Comparator.comparingLong(change -> change.at("/source/lsn").asLong()));
        return found;
    }

    private static void poll(KafkaConsumer<String, String> consumer, String payment, List<JsonNode> found, Duration wait) {
        for (var message : consumer.poll(wait)) {
            assertThat(message.key()).matches("\\{\"(id|payment_intent_id)\":\"pi_.*\"}");
            if (message.key().contains(payment)) {
                found.add(JSON.readTree(message.value()));
            }
        }
    }

    private static String summary(JsonNode change) {
        return change.path("op").asString() + " " + change.at("/source/table").asString() + " " + change.at("/after/status").asString();
    }

    private static void assertColumns(JsonNode change, String example) throws Exception {
        var contract = JSON.readTree(Files.readString(Path.of("../contracts/events/examples", example)));
        assertThat(change.path("after").propertyNames()).containsExactlyInAnyOrderElementsOf(contract.path("after").propertyNames());
    }

    private static String connectorConfig(int port) throws Exception {
        var uri = URI.create("http://localhost:" + port + "/connectors?expand=info&expand=status");
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    private static int freePort() throws Exception {
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("0.0.0.0"))) {
            return socket.getLocalPort();
        }
    }
}
