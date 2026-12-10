package com.engineeringwithspringboot.apidesign;

import java.time.Duration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/** The same images and settings as compose.yaml: Postgres with pg_stat_statements, Keycloak with realm `ewsb`. */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final DockerImageName POSTGRES = DockerImageName.parse("postgres:18.7-alpine");
    public static final DockerImageName KEYCLOAK = DockerImageName.parse("quay.io/keycloak/keycloak:26.8.2");

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(POSTGRES)
                .withDatabaseName("tickets").withUsername("tickets").withPassword("tickets")
                .withCommand("postgres", "-c", "shared_preload_libraries=pg_stat_statements");
    }

    @Bean
    GenericContainer<?> keycloak() {
        return new GenericContainer<>(KEYCLOAK)
                .withCommand("start-dev", "--import-realm")
                .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
                .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", "admin")
                .withCopyFileToContainer(MountableFile.forHostPath("keycloak/realm-ewsb.json"),
                        "/opt/keycloak/data/import/realm-ewsb.json")
                .withExposedPorts(8080)
                // The realm sets sslRequired=none: Keycloak sees Docker's port forwarding as an external address.
                .waitingFor(Wait.forHttp("/realms/ewsb/.well-known/openid-configuration").forStatusCode(200)
                        .withStartupTimeout(Duration.ofMinutes(3)));
    }

    /** The resource server trusts tokens issued at the address tests reach Keycloak on. */
    @Bean
    DynamicPropertyRegistrar keycloakIssuer(GenericContainer<?> keycloak) {
        return registry -> registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri",
                () -> "http://%s:%d/realms/ewsb".formatted(keycloak.getHost(), keycloak.getMappedPort(8080)));
    }
}
