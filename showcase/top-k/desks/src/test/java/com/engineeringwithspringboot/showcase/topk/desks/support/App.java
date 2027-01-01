package com.engineeringwithspringboot.showcase.topk.desks.support;

import com.engineeringwithspringboot.showcase.topk.desks.DesksApplication;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The service as it runs, configured by its variables only. Dueslip isn't there, unless a test says where. On 127.0.0.1, or another process may have its port there. */
public final class App implements AutoCloseable {

    public static final String TOKEN = "test-token-of-the-desks";
    public static final JsonMapper JSON = JsonMapper.shared();

    public final ConfigurableApplicationContext context;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /** @param more {@code NAME=value}, instead of the usual ones; {@code NAME} alone: a variable that isn't set */
    public App(String... more) {
        var settings = new ArrayList<>(List.of("--PORT=0", "--MANAGEMENT_PORT=0", "--server.address=127.0.0.1",
                "--management.server.address=127.0.0.1", "--management.tracing.export.enabled=false", "--LOG_FORMAT=",
                "--DESKS_DB_URL=" + Postgres.url("desks"),
                "--DESKS_DB_PASSWORD=" + Postgres.PASSWORD,
                "--DESK_PASS_KEY=test-key-of-the-passes-of-all-desks",
                "--GATEWAY_TO_DESKS_TOKEN=" + TOKEN,
                "--OPENING_FIGURES=../contracts/data/opening.csv",
                "--DUESLIP_URL=http://127.0.0.1:9",                                     // nobody is there
                "--DESKS_RETRY_FIRST=100ms", "--DESKS_RETRY_MOST=400ms",
                "--desks.first-loans=0", "--desks.seal-every=100ms", "--desks.look-every=20ms",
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

    /** On books of its own, against this Dueslip. */
    public static App on(String database, FakeDueslip dueslip, String... more) {
        var settings = new ArrayList<>(List.of("DESKS_DB_URL=" + Postgres.url(database), "DUESLIP_URL=" + dueslip.url()));
        settings.addAll(List.of(more));
        return new App(settings.toArray(String[]::new));
    }

    /** As the gateway: how things stand now. */
    public JsonNode standing() {
        return press("GET", "/api/demo/desks", null);
    }

    /** A button; it has to work, now or in a moment ({@link Patience}). */
    public JsonNode press(String method, String path, String body) {
        var answer = ask(method, path, body, TOKEN);
        if (answer.statusCode() == 503) {
            throw new Patience.NotNow(method + " " + path + ": " + answer.body());
        }
        if (answer.statusCode() / 100 != 2) {
            throw new AssertionError(method + " " + path + ": " + answer.statusCode() + " " + answer.body());
        }
        return JSON.readTree(answer.body());
    }

    public HttpResponse<String> ask(String method, String path, String body, String token) {
        var request = HttpRequest.newBuilder(uri("local.server.port", path)).timeout(Duration.ofSeconds(10))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("X-Caller-Token", token);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        return send(request.build());
    }

    public HttpResponse<String> get(String path) {
        return get("local.server.port", path);
    }

    /** From its actuator, on the port of its own. */
    public HttpResponse<String> manage(String path) {
        return get("local.management.port", path);
    }

    private HttpResponse<String> get(String port, String path) {
        return send(HttpRequest.newBuilder(uri(port, path)).timeout(Duration.ofSeconds(10)).build());
    }

    private URI uri(String port, String path) {
        return URI.create("http://127.0.0.1:" + context.getEnvironment().getRequiredProperty(port) + path);
    }

    private HttpResponse<String> send(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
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
