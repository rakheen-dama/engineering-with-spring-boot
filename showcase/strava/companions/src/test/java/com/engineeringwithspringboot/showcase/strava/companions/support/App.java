package com.engineeringwithspringboot.showcase.strava.companions.support;

import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.companions.CompanionsApplication;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The companions as compose runs them, against a {@link PublicApi}, on a journal folder of the test's. */
public final class App implements AutoCloseable {

    public static final String TOKEN = "token-gateway-companions";
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    public final ConfigurableApplicationContext context;

    public App(PublicApi api, Path folder, String... more) {
        var settings = new ArrayList<>(List.of("--PORT=0", "--MANAGEMENT_PORT=0", "--management.tracing.export.enabled=false",
                "--LOG_FORMAT=", "--GATEWAY_TO_COMPANIONS_TOKEN=" + TOKEN, "--FELLMARK_URL=" + api.uri(), "--JOURNAL_DIR=" + folder,
                "--companions.save-backoff=2ms", "--companions.save-again-every=100ms",
                "--companions.live-timeout=10s"));
        settings.addAll(List.of(more));
        context = new SpringApplicationBuilder(CompanionsApplication.class)
                .properties("spring.config.name=" + CompanionsApplication.CONFIG_NAME).run(settings.toArray(String[]::new));
    }

    public App seeded() {
        await().atMost(Duration.ofSeconds(60)).until(() -> companions().get("seeded").asBoolean());
        return this;
    }

    public JsonNode companions() {
        return JsonMapper.shared().readTree(send("GET", "/api/companions", null).body());
    }

    public JsonNode companion(String id) {
        return companions().get("items").valueStream().filter(one -> one.at("/athlete/athleteId").asString().equals(id))
                .findFirst().orElseThrow();
    }

    public HttpResponse<String> send(String method, String path, String body) {
        return send(request(method, path, body).header("X-Caller-Token", TOKEN).header("X-Athlete-Id", "ada"));
    }

    public HttpRequest.Builder request(String method, String path, String body) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port("local.server.port") + path))
                .header("Content-Type", "application/json")
                .method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body));
    }

    public static HttpResponse<String> send(HttpRequest.Builder request) {
        try {
            return HTTP.send(request.timeout(Duration.ofSeconds(20)).build(), BodyHandlers.ofString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    public int port(String name) {
        return context.getEnvironment().getRequiredProperty(name, Integer.class);
    }

    /** What a phone that dies now leaves behind: its storage as it is, without the app having a chance to tidy up. */
    public static Path asItIsNow(Path folder, Path copy) {
        try (var files = Files.list(folder)) {
            Files.createDirectories(copy);
            for (var file : files.toList()) {
                Files.copy(file, copy.resolve(file.getFileName()));
            }
            return copy;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void close() {
        context.close();
    }
}
