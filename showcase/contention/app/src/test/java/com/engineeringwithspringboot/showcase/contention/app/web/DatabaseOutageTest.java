package com.engineeringwithspringboot.showcase.contention.app.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The database hangs (a paused container), then comes back: 503 and not ready in between, no restart needed. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "FRONTROW_DB_PASSWORD=unused", "management.server.port=0", "management.tracing.export.enabled=false", "LOG_FORMAT=",
        "spring.datasource.hikari.connection-timeout=1000",
        "spring.datasource.hikari.data-source-properties.socketTimeout=2"})
@Testcontainers
class DatabaseOutageTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");

    private static final List<SpanData> SPANS = new CopyOnWriteArrayList<>();

    @TestConfiguration(proxyBeanMethods = false)
    static class Tracing {

        @Bean
        SpanProcessor collectSpans() {
            return SimpleSpanProcessor.create(new SpanExporter() {
                @Override
                public CompletableResultCode export(Collection<SpanData> spans) {
                    SPANS.addAll(spans);
                    return CompletableResultCode.ofSuccess();
                }

                @Override
                public CompletableResultCode flush() {
                    return CompletableResultCode.ofSuccess();
                }

                @Override
                public CompletableResultCode shutdown() {
                    return CompletableResultCode.ofSuccess();
                }
            });
        }
    }

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @LocalServerPort
    int port;
    @LocalManagementPort
    int managementPort;

    @Test
    void answers503UntilTheDatabaseIsBack() throws Exception {
        assertThat(get(port, "/api/events").statusCode()).isEqualTo(200);
        var docker = DockerClientFactory.instance().client();
        docker.pauseContainerCmd(POSTGRES.getContainerId()).exec();
        try {
            var answer = get(port, "/api/events");
            assertThat(answer.statusCode()).isEqualTo(503);
            assertThat(answer.headers().firstValue("Content-Type")).hasValue("application/problem+json");
            assertThat(answer.body()).contains("the database is unavailable", "database-unavailable");
            assertThat(get(managementPort, "/actuator/health/readiness").statusCode()).isEqualTo(503);
            assertThat(get(managementPort, "/actuator/health/liveness").statusCode()).isEqualTo(200);
            assertThat(get(managementPort, "/actuator/health/traffic").statusCode())
                    .as("what Kubernetes probes: somebody has to answer the 503").isEqualTo(200);
            var span = SPANS.stream().filter(s -> s.getTraceId().equals(answer.headers().firstValue("X-Trace-Id").orElseThrow()))
                    .findFirst().orElseThrow();
            assertThat(span.getStatus().getStatusCode()).as("the request's span says it failed").isEqualTo(StatusCode.ERROR);
        } finally {
            docker.unpauseContainerCmd(POSTGRES.getContainerId()).exec();
        }
        Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            assertThat(get(port, "/api/events").statusCode()).isEqualTo(200);
            assertThat(get(managementPort, "/actuator/health/readiness").statusCode()).isEqualTo(200);
        });
    }

    private static HttpResponse<String> get(int port, String path) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
