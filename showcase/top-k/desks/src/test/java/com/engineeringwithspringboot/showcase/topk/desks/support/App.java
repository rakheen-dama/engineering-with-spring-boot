package com.engineeringwithspringboot.showcase.topk.desks.support;

import com.engineeringwithspringboot.showcase.topk.desks.DesksApplication;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/** The service as it runs, configured by its variables only. Dueslip isn't there. On 127.0.0.1, or another process may have its port there. */
public final class App implements AutoCloseable {

    public final ConfigurableApplicationContext context;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /** @param more {@code NAME=value}, instead of the usual ones; {@code NAME} alone: a variable that isn't set */
    public App(String... more) {
        var settings = new ArrayList<>(List.of("--PORT=0", "--MANAGEMENT_PORT=0", "--server.address=127.0.0.1",
                "--management.server.address=127.0.0.1", "--management.tracing.export.enabled=false", "--LOG_FORMAT=",
                "--DESKS_DB_URL=" + Postgres.url("desks"),
                "--DESKS_DB_PASSWORD=" + Postgres.PASSWORD,
                "--DESK_PASS_KEY=test-key-of-the-passes-of-all-desks",
                "--GATEWAY_TO_DESKS_TOKEN=test-token-of-the-desks",
                "--DEMO=true"));
        for (var setting : more) {
            var name = setting.split("=", 2)[0];
            settings.removeIf(usual -> usual.startsWith("--" + name + "="));
            if (!setting.equals(name)) {
                settings.add("--" + setting);
            }
        }
        context = new SpringApplicationBuilder(DesksApplication.class).properties("spring.config.name=" + DesksApplication.CONFIG_NAME)
                .run(settings.toArray(String[]::new));
    }

    public HttpResponse<String> get(String path) {
        return get("local.server.port", path);
    }

    /** From its actuator, on the port of its own. */
    public HttpResponse<String> manage(String path) {
        return get("local.management.port", path);
    }

    private HttpResponse<String> get(String port, String path) {
        try {
            return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + context.getEnvironment().getRequiredProperty(port) + path))
                    .timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void close() {
        context.close();
        http.close();
    }
}
