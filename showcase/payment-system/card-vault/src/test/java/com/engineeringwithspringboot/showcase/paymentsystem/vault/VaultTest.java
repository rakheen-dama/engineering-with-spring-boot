package com.engineeringwithspringboot.showcase.paymentsystem.vault;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.vault.support.StubNetwork;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SpanProcessor;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The vault on its own database, as its own user, with a stub for the card network. The deadline is 1 s here, not 8. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=card-vault", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "TRACING_SAMPLING=1.0", "VAULT_DB_PASSWORD=" + VaultTest.PASSWORD,
        "GATEWAY_TO_VAULT_TOKEN=" + VaultTest.GATEWAY, "PAYMENTS_TO_VAULT_TOKEN=" + VaultTest.PAYMENTS,
        "VAULT_DATA_KEY=0123456789abcdef0123456789abcdef", "VAULT_TO_NETWORK_TOKEN=test-token-vault-to-network",
        "VAULT_NETWORK_TIMEOUT=1s", "VAULT_SWEEP_INTERVAL=200ms"})
public abstract class VaultTest {

    static final String PASSWORD = "test-password";
    public static final String GATEWAY = "test-token-gateway-to-vault";
    public static final String PAYMENTS = "test-token-payments-to-vault";
    protected static final String MERCHANT = "m_000000000000000000000001";
    protected static final JsonMapper JSON = JsonMapper.builder().build();

    protected static final StubNetwork NETWORK = new StubNetwork();
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withEnv(Map.of("PAYMENTS_DB_PASSWORD", PASSWORD, "VAULT_DB_PASSWORD", PASSWORD,
                    "RECONCILIATION_DB_PASSWORD", PASSWORD, "WEBHOOKS_DB_PASSWORD", PASSWORD,
                    "CARDNETWORK_DB_PASSWORD", PASSWORD, "SHOP_DB_PASSWORD", PASSWORD, "PAYMENTS_CDC_PASSWORD", PASSWORD))
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sh"), 0755),
                    "/docker-entrypoint-initdb.d/init.sh");

    static {
        POSTGRES.start();           // one for every test class; Testcontainers removes it when the JVM ends
    }

    @DynamicPropertySource
    static void addresses(DynamicPropertyRegistry registry) {
        registry.add("VAULT_DB_URL", () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432)
                + "/vault");
        registry.add("CARD_NETWORK_URL", NETWORK::url);
    }

    /** Every finished span, as text: names, attributes, events with their exceptions. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Spans implements SpanProcessor {

        static final List<String> FINISHED = new CopyOnWriteArrayList<>();

        @Bean
        static SpanProcessor recordingSpanProcessor() {
            return new Spans();
        }

        @Override
        public void onStart(Context parent, ReadWriteSpan span) {
        }

        @Override
        public boolean isStartRequired() {
            return false;
        }

        @Override
        public void onEnd(ReadableSpan span) {
            FINISHED.add(span.toSpanData().toString());
        }

        @Override
        public boolean isEndRequired() {
            return true;
        }
    }

    @LocalServerPort
    protected int port;

    @Autowired
    protected JdbcClient jdbc;

    @BeforeEach
    void networkApproves() {
        NETWORK.replies(StubNetwork.APPROVE);
    }

    protected record Answer(int status, JsonNode body) {

        public String text(String field) {
            return body.required(field).asString();
        }
    }

    protected static String reference() {
        return "tx_" + String.format("%024d", ThreadLocalRandom.current().nextLong(Long.MAX_VALUE));
    }

    protected Answer charge(String token, String reference) {
        return charge(token, reference, MERCHANT);
    }

    protected Answer charge(String token, String reference, String merchant) {
        return post("/internal/authorizations", PAYMENTS, null, JSON.writeValueAsString(Map.of("reference", reference,
                "order", "pi_of_" + reference, "merchantId", merchant, "amount", 2499, "currency", "usd", "token", token)));
    }

    /** What the card fields do. */
    protected String token(String number) {
        var answer = tokenize(plaintext(number, 12, 2040, "123", now()));
        assertThat(answer.status()).isEqualTo(201);
        return answer.text("id");
    }

    protected Answer tokenize(String plaintext) {
        var key = key();
        return tokenize(key.required("keyId").asString(), encrypt(key.required("jwk"), plaintext));
    }

    protected Answer tokenize(String keyId, String ciphertext) {
        return post("/v1/tokens", GATEWAY, MERCHANT, JSON.writeValueAsString(
                Map.of("encryptedCard", Map.of("version", 1, "keyId", keyId, "ciphertext", ciphertext))));
    }

    protected static String plaintext(String number, int month, int year, String cvc, long issuedAt) {
        return "{\"number\":\"" + number + "\",\"expMonth\":" + month + ",\"expYear\":" + year + ",\"cvc\":\"" + cvc
                + "\",\"issuedAt\":" + issuedAt + "}";
    }

    protected long now() {
        return key().required("now").asLong();
    }

    protected JsonNode key() {
        return JSON.readTree(get("/v1/elements/key", GATEWAY).getBody());
    }

    protected static String encrypt(JsonNode jwk, String plaintext) {
        try {
            var key = KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(number(jwk, "n"), number(jwk, "e")));
            var cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key,
                    new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));
            return Base64.getEncoder().encodeToString(cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static BigInteger number(JsonNode jwk, String field) {
        return new BigInteger(1, Base64.getUrlDecoder().decode(jwk.required(field).asString()));
    }

    protected ResponseEntity<String> get(String path, String caller) {
        return RestClient.create("http://127.0.0.1:" + port).get().uri(java.net.URI.create("http://127.0.0.1:" + port + path))
                .header("X-Caller-Token", caller).retrieve().onStatus(s -> true, (request, response) -> { })
                .toEntity(String.class);
    }

    protected Answer post(String path, String caller, String merchant, String body) {
        var response = RestClient.create("http://127.0.0.1:" + port).post().uri(path)
                .header("X-Caller-Token", caller).contentType(MediaType.APPLICATION_JSON)
                .headers(h -> {
                    if (merchant != null) {
                        h.set("X-Merchant-Id", merchant);
                    }
                })
                .body(body).retrieve().onStatus(s -> true, (request, r) -> { }).toEntity(String.class);
        return new Answer(response.getStatusCode().value(), JSON.readTree(response.getBody()));
    }

    /** The row as the database has it. */
    protected record Row(boolean hasNumber, boolean used, boolean erased, String reference, String last4) {
    }

    protected Row row(String token) {
        return jdbc.sql("""
                SELECT number_ciphertext IS NOT NULL OR number_nonce IS NOT NULL AS has_number, used_at IS NOT NULL AS used,
                       erased_at IS NOT NULL AS erased, reference, last4
                FROM cards WHERE token = ?""").param(token).query(Row.class).single();
    }
}
