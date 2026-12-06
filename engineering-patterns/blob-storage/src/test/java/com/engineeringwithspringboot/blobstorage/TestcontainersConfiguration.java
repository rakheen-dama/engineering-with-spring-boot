package com.engineeringwithspringboot.blobstorage;

import com.engineeringwithspringboot.blobstorage.storage.StorageProperties;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.testcontainers.Testcontainers;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    static final String ACCESS_KEY = "rustfsadmin";
    static final String SECRET_KEY = "rustfsadmin";

    // Where RustFS sends bucket events. host.testcontainers.internal is Testcontainers'
    // name for "the machine running the tests"; port 18080 is tunnelled to the app's
    // real (random) port once the web server is up. See ExposeAppToStorage.
    static final int APP_PORT_SEEN_BY_STORAGE = 18080;
    static final String APP_ORIGIN_SEEN_BY_STORAGE =
            "http://host.testcontainers.internal:" + APP_PORT_SEEN_BY_STORAGE;

    @Bean
    @ServiceConnection
    PostgreSQLContainer<?> postgres() {
        return new PostgreSQLContainer<>(DockerImageName.parse("postgres:18-alpine"));
    }

    // RustFS: an S3-compatible server. The image's entrypoint starts the server on
    // port 9000 with /data as its volume; /health/ready answers 503 until it can serve.
    @Bean
    GenericContainer<?> rustfs(@Value("${storage.events.token}") String webhookToken) {
        return new GenericContainer<>(DockerImageName.parse("rustfs/rustfs:1.0.7"))
                .withExposedPorts(9000)
                .withEnv("RUSTFS_ACCESS_KEY", ACCESS_KEY)
                .withEnv("RUSTFS_SECRET_KEY", SECRET_KEY)
                .withEnv("RUSTFS_CONSOLE_ENABLE", "false")
                // A webhook target with id "app": arn:rustfs:sqs:us-east-1:app:webhook.
                // It only fires for buckets the app subscribes (storage.events.target-arn).
                .withEnv("RUSTFS_NOTIFY_ENABLE", "true")
                .withEnv("RUSTFS_NOTIFY_WEBHOOK_ENABLE_APP", "on")
                .withEnv("RUSTFS_NOTIFY_WEBHOOK_ENDPOINT_APP", APP_ORIGIN_SEEN_BY_STORAGE + "/storage-events")
                .withEnv("RUSTFS_NOTIFY_WEBHOOK_AUTH_TOKEN_APP", webhookToken)
                // RustFS refuses webhooks to private addresses unless the exact origin is
                // allowed. It reads this once at startup, hence the fixed port above.
                .withEnv("RUSTFS_OUTBOUND_ALLOW_ORIGINS", APP_ORIGIN_SEEN_BY_STORAGE)
                .withAccessToHost(true)
                .waitingFor(Wait.forHttp("/health/ready").forPort(9000).forStatusCode(200));
    }

    @Bean
    @Primary
    StorageProperties storageProperties(GenericContainer<?> rustfs) {
        return new StorageProperties(
                "http://" + rustfs.getHost() + ":" + rustfs.getMappedPort(9000),
                "us-east-1",
                "test-files",
                ACCESS_KEY,
                SECRET_KEY);
    }

    @Bean
    ExposeAppToStorage exposeAppToStorage() {
        return new ExposeAppToStorage();
    }

    // The app's port is only known once it is listening, but RustFS had to be told a
    // fixed origin when it started. So as soon as the web server is up, tunnel
    // host.testcontainers.internal:18080 to it. Only contexts with a real web server
    // (RANDOM_PORT) get this event; the tunnel is JVM-wide, so only one such context
    // per test run may use it.
    static class ExposeAppToStorage implements ApplicationListener<WebServerInitializedEvent> {
        @Override
        public void onApplicationEvent(WebServerInitializedEvent event) {
            Testcontainers.exposeHostPorts(
                    Map.of(event.getWebServer().getPort(), APP_PORT_SEEN_BY_STORAGE));
        }
    }
}
