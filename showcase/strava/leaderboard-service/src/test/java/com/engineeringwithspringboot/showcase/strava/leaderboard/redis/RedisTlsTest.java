package com.engineeringwithspringboot.showcase.strava.leaderboard.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.strava.leaderboard.LeaderboardProperties;
import io.lettuce.core.api.sync.RedisCommands;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** REDIS_TLS, which a managed cache needs: a server that speaks nothing but TLS, with a certificate for 127.0.0.1 only. */
@Testcontainers
class RedisTlsTest {

    private static final String PASSWORD = "test-redis-password";
    private static final String TRUST = "javax.net.ssl.trustStore";
    private static final String TRUST_PASSWORD = "javax.net.ssl.trustStorePassword";
    private static final Path KEYS;

    @Container
    private static final GenericContainer<?> SERVER = new GenericContainer<>("redis:8.12.1-alpine").withExposedPorts(6379)
            .withCommand("redis-server", "--port", "0", "--tls-port", "6379", "--tls-auth-clients", "no",
                    "--tls-cert-file", "/tls.crt", "--tls-key-file", "/tls.key", "--tls-ca-cert-file", "/tls.crt",
                    "--user", "leaderboard", "on", ">" + PASSWORD, "~board:*", "+@all")
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));

    private Redis redis;

    static {
        try {
            KEYS = Files.createTempDirectory("redis-tls").resolve("keys.p12");
            var made = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(), "-genkeypair",
                    "-alias", "redis", "-keyalg", "RSA", "-dname", "CN=redis", "-ext", "SAN=ip:127.0.0.1", "-validity", "2",
                    "-storetype", "PKCS12", "-keystore", KEYS.toString(), "-storepass", PASSWORD).inheritIO().start();
            assertThat(made.waitFor()).isZero();
            var store = KeyStore.getInstance(KEYS.toFile(), PASSWORD.toCharArray());
            SERVER.withCopyToContainer(pem("CERTIFICATE", store.getCertificate("redis").getEncoded()), "/tls.crt")
                    .withCopyToContainer(pem("PRIVATE KEY", store.getKey("redis", PASSWORD.toCharArray()).getEncoded()), "/tls.key");
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @AfterEach
    void close() {
        System.clearProperty(TRUST);
        System.clearProperty(TRUST_PASSWORD);
        redis.destroy();
    }

    @Test
    void connects() {
        trust();
        connect("127.0.0.1");
        String answer = redis.ask(RedisCommands::ping);
        assertThat(answer).isEqualTo("PONG");
    }

    @Test
    void refusesACertificateNobodyVouchesFor() {
        connect("127.0.0.1");
        assertAway();
    }

    @Test
    void refusesACertificateForAnotherName() throws IOException {
        new Socket("localhost", SERVER.getMappedPort(6379)).close();         // the server is there under that name too
        trust();
        connect("localhost");
        assertAway();
    }

    private void connect(String host) {
        redis = new Redis(new LeaderboardProperties(null, null, null, new LeaderboardProperties.Redis(host, SERVER.getMappedPort(6379), true,
                "leaderboard", PASSWORD, Duration.ofSeconds(5), Duration.ofSeconds(1))));
        redis.connect();
    }

    private void assertAway() {
        assertThatThrownBy(() -> redis.ask(RedisCommands::ping)).isInstanceOf(Redis.Away.class);
    }

    /** As if a public authority had signed it. The JVM looks at these whenever it makes a TLS context. */
    private static void trust() {
        System.setProperty(TRUST, KEYS.toString());
        System.setProperty(TRUST_PASSWORD, PASSWORD);
    }

    private static Transferable pem(String what, byte[] der) {
        return Transferable.of("-----BEGIN %s-----\n%s\n-----END %s-----\n".formatted(what,
                Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der), what), 0644);
    }
}
