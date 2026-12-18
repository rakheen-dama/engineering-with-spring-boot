package com.engineeringwithspringboot.showcase.digitalwallet.wallet.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.WalletProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Api;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Ids;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Kafka;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Postgres;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Together;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.TraceContexts;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.WalletTest;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** Events reach Kafka whatever happens to it, in order for each person. With a Kafka and a database of its own. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=wallet-service", "management.server.port=0", "LOG_FORMAT=", "TRACING_SAMPLING=1.0",
        "management.tracing.export.enabled=true", "OTLP_TRACES_ENDPOINT=http://127.0.0.1:9/v1/traces",
        "WALLET_DB_PASSWORD=" + Postgres.PASSWORD, "WALLET_OWNER_DB_PASSWORD=" + Postgres.PASSWORD,
        "wallet.ledger-check.first-after=1h", "GATEWAY_TO_WALLET_TOKEN=" + WalletTest.GATEWAY,
        "FUNDING_TO_WALLET_TOKEN=" + WalletTest.FUNDING})
@DirtiesContext
class OutboxRelayTest {

    private static final String TOPIC = "wallet.movements";
    private static final String DATABASE = "wallet_relay";
    private static final Kafka KAFKA = new Kafka();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @DynamicPropertySource
    static void servers(DynamicPropertyRegistry registry) throws SQLException {
        var url = Postgres.another(DATABASE);
        registry.add("WALLET_DB_URL", () -> url);
        registry.add("KAFKA_BOOTSTRAP_SERVERS", KAFKA::address);
    }

    @AfterAll
    static void stopKafka() {
        KAFKA.close();
    }

    @LocalServerPort
    private int port;
    @LocalManagementPort
    private int managementPort;
    @Autowired
    private JdbcClient db;
    @Autowired
    private PlatformTransactionManager transactions;
    @Autowired
    private KafkaTemplate<String, String> kafka;
    @Autowired
    private MovementsTopic topic;
    @Autowired
    private TraceContexts traces;
    @Autowired
    private WalletProperties properties;

    private Api api;

    @BeforeEach
    void api() {
        api = new Api(port);
    }

    /** J7: payments go on, nothing is held open meanwhile, and everyone hears of everything, in order. */
    @Test
    void kafkaGoesAndComesBack() throws Exception {
        var ada = open();
        var people = List.of(open(), open(), open());
        topUp(ada);
        awaitSent();
        assertThat(api.get("/api/outbox", ada).get("/facts/0/text")).isEqualTo("notifications are up to date");
        assertThat(KAFKA.partitions(TOPIC)).isEqualTo(3);
        assertThat(KAFKA.setting(TOPIC, "retention.ms")).isEqualTo(String.valueOf(Duration.ofDays(7).toMillis()));

        KAFKA.kill();
        try {
            for (int i = 0; i < 30; i++) {
                var started = System.nanoTime();
                assertThat(pay(ada, people.get(i % 3), i + 1)).isEqualTo(201);
                assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
            }
            assertThat(RestClient.create("http://127.0.0.1:" + managementPort).get().uri("/actuator/health/readiness")
                    .retrieve().body(String.class)).contains("\"status\":\"UP\"");
            var behind = api.get("/api/outbox", ada);
            assertThat(behind.number("/waiting")).isEqualTo(30);
            assertThat(behind.json().get("oldestAt").isNull()).isFalse();
            assertThat(behind.get("/facts/0/text")).isEqualTo("notifications behind: 30 waiting in the outbox");

            // The batch that met the outage ends; from then on no transaction is open for longer than a moment.
            await().atMost(Duration.ofSeconds(10)).during(Duration.ofSeconds(4)).pollInterval(Duration.ofMillis(100))
                    .until(() -> openForAWhile() == 0);
            assertThat(waiting()).isEqualTo(30);
        } finally {
            KAFKA.startAgain();
        }
        awaitSent();

        var messages = KAFKA.read(TOPIC);
        for (var person : people) {
            assertThat(new LinkedHashSet<>(told(messages, person))).as("each once or again, never out of order")
                    .containsExactlyElementsOf(written(person)).hasSize(10);
        }
        assertThat(api.get("/api/outbox", ada).get("/facts/0/text")).isEqualTo("notifications are up to date");
    }

    /** Three instances at once: each event is sent by one of them, so nobody's overtake each other. */
    @Test
    void twoRelaysDoNotSendTheSameEvents() {
        var people = IntStream.range(0, 10).mapToObj(i -> Ids.next("usr_")).toList();
        db.sql("""
                INSERT INTO outbox (message_key, payload)
                SELECT (:people::text[])[1 + n % 10], '{"movementId": "' || n || '"}' FROM generate_series(1, 6000) AS n""")
                .param("people", people.toArray(String[]::new)).update();

        Together.run(2, i -> {                                  // and the scheduled one
            var relay = new OutboxRelay(db, transactions, new KafkaTemplate<>(ownProducer()), topic, traces, properties);
            for (int run = 0; run < 2_000 && waiting() > 0; run++) {
                relay.run();
            }
            return null;
        });
        awaitSent();

        var messages = KAFKA.read(TOPIC);
        for (var person : people) {
            assertThat(told(messages, person)).hasSize(600).containsExactlyElementsOf(written(person));
        }
    }

    /** Kafka won't take the fourth: those before it are sent, and what comes after it waits, instead of overtaking it. */
    @Test
    void aBatchStopsAtItsFirstFailure() {
        var person = Ids.next("usr_");
        db.sql("""
                INSERT INTO outbox (message_key, payload)
                SELECT :person, '{"movementId": "' || n || '", "filler": "' || repeat('x', CASE n WHEN 4 THEN 2000000 ELSE 1 END) || '"}'
                FROM generate_series(1, 8) AS n""").param("person", person).update();

        try {
            await().atMost(Duration.ofSeconds(20)).until(() -> waiting() == 5);
            await().during(Duration.ofSeconds(1)).until(() -> waiting() == 5);
            assertThat(told(KAFKA.read(TOPIC), person)).containsExactly("1", "2", "3");
        } finally {
            db.sql("DELETE FROM outbox WHERE message_key = :person AND length(payload) > 1000").param("person", person).update();
        }
        awaitSent();
        assertThat(told(KAFKA.read(TOPIC), person)).containsExactly("1", "2", "3", "5", "6", "7", "8");
    }

    @Test
    void anEventContinuesTheTraceOfItsRequest() {
        var ada = open();
        var headers = Api.headers(WalletTest.FUNDING, null, UUID.randomUUID().toString());
        headers.put("traceparent", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");
        assertThat(api.call("POST", "/internal/postings", posting(ada, Ids.next("tu_")), headers).status()).isEqualTo(201);
        awaitSent();

        var message = KAFKA.read(TOPIC).stream().filter(m -> m.key().equals(ada)).findFirst().orElseThrow();
        assertThat(Kafka.header(message, "traceparent")).matches("00-0af7651916cd43dd8448eb211c80319c-[0-9a-f]{16}-01")
                .doesNotContain("b7ad6b7169203331");
        assertThat(JSON.readTree(message.value()).get("kind").asString()).isEqualTo("top_up");
    }

    private ProducerFactory<String, String> ownProducer() {
        return kafka.getProducerFactory().copyWithConfigurationOverride(Map.of());
    }

    private String open() {
        return api.post("/api/people", null, null, "{\"handle\":\"" + UUID.randomUUID().toString().substring(0, 18)
                + "\",\"name\":\"Somebody\",\"kind\":\"person\"}").get("/userId");
    }

    private void topUp(String person) {
        assertThat(api.internal("/internal/postings", UUID.randomUUID().toString(), posting(person, Ids.next("tu_"))).status())
                .isEqualTo(201);
    }

    private String posting(String person, String reference) {
        return "{\"kind\":\"top_up\",\"accountId\":\"%s\",\"amount\":10000,\"reference\":\"%s\"}".formatted(
                api.internal("/internal/accounts/" + person).get("/accountId"), reference);
    }

    private int pay(String from, String to, long amount) {
        return api.post("/api/transfers", from, UUID.randomUUID().toString(), "{\"to\":\"%s\",\"amount\":%d}".formatted(
                api.get("/api/wallet", to).get("/handle"), amount)).status();
    }

    private void awaitSent() {
        await().atMost(Duration.ofSeconds(90)).until(() -> waiting() == 0);
    }

    private long waiting() {
        return db.sql("SELECT count(*) FROM outbox WHERE sent_at IS NULL").query(Long.class).single();
    }

    /** The movements somebody was told about, in the order of the topic. */
    private static List<String> told(List<ConsumerRecord<String, String>> messages, String person) {
        var told = new ArrayList<String>();
        for (var message : messages) {
            if (message.key().equals(person)) {
                told.add(JSON.readTree(message.value()).get("movementId").asString());
            }
        }
        return told;
    }

    private List<String> written(String person) {
        return db.sql("SELECT payload::jsonb ->> 'movementId' FROM outbox WHERE message_key = :person ORDER BY id")
                .param("person", person).query(String.class).list();
    }

    private static int openForAWhile() throws SQLException {
        try (var admin = Postgres.as("postgres", "postgres", DATABASE); var statement = admin.createStatement();
             var rows = statement.executeQuery("""
                     SELECT count(*) FROM pg_stat_activity
                     WHERE datname = current_database() AND usename = 'wallet' AND now() - xact_start > interval '500 ms'""")) {
            rows.next();
            return rows.getInt(1);
        }
    }
}
