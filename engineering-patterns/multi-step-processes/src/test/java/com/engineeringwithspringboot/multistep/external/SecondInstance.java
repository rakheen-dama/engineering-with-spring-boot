package com.engineeringwithspringboot.multistep.external;

import com.engineeringwithspringboot.multistep.MultiStepApplication;
import com.engineeringwithspringboot.multistep.MultiStepProperties;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.kafka.autoconfigure.KafkaConnectionDetails;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * A second, independent copy of the app (its own JVM objects, its own memory) on the
 * same Postgres, Kafka and Temporal: "instance B" behind the load balancer. It serves
 * HTTP only, with its Kafka listeners and Temporal worker switched off so it doesn't
 * steal partitions or tasks from the other tests' instance.
 */
final class SecondInstance implements AutoCloseable {

    private final ConfigurableApplicationContext context;
    private final HttpClient http = HttpClient.newHttpClient();

    SecondInstance(JdbcConnectionDetails db, KafkaConnectionDetails kafka, MultiStepProperties properties) {
        // Command-line arguments: they outrank application.yaml (builder.properties() would not).
        var args = Map.of(
                        "spring.datasource.url", db.getJdbcUrl(),
                        "spring.datasource.username", db.getUsername(),
                        "spring.datasource.password", db.getPassword(),
                        "spring.kafka.bootstrap-servers", String.join(",", kafka.getBootstrapServers()),
                        "spring.kafka.listener.auto-startup", "false",
                        "multistep.temporal.target", properties.temporal().target(),
                        "multistep.temporal.worker-enabled", "false",
                        "multistep.dbos.executor-id", "instance-b",
                        "multistep.cdc.enabled", "false",
                        "server.port", "0")
                .entrySet().stream()
                .map(e -> "--" + e.getKey() + "=" + e.getValue())
                .toArray(String[]::new);
        this.context = new SpringApplicationBuilder(MultiStepApplication.class).profiles("test").run(args);
    }

    /** What the warehouse scanner does: an HTTP call that happens to land on this instance. */
    void postPicked(long orderId) throws IOException, InterruptedException {
        int port = context.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
        var request = HttpRequest.newBuilder(URI.create("http://localhost:%d/orders/%d/picked".formatted(port, orderId)))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 202) {
            throw new IllegalStateException("instance B answered " + response.statusCode() + ": " + response.body());
        }
    }

    @Override
    public void close() {
        context.close();
    }
}
