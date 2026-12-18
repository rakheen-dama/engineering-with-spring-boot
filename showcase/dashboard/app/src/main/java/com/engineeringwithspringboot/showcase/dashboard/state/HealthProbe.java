package com.engineeringwithspringboot.showcase.dashboard.state;

import com.engineeringwithspringboot.showcase.dashboard.DashboardProperties;
import com.engineeringwithspringboot.showcase.dashboard.exec.Env;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * Asks a running app's entry point whether every service is ready ({@code /api/system/health}). Locally that is
 * {@code http://localhost:31100}; on k3d the load balancer at {@code 127.0.0.1:38080} with {@code Host: <id>.localhost},
 * because Java on macOS doesn't resolve {@code *.localhost} as browsers and curl do.
 */
@Component
public class HealthProbe {

    static {
        // Must be set before the JDK HttpClient's first use (DashboardApplication.main sets it too).
        System.setProperty("jdk.httpclient.allowRestrictedHeaders", "host");
    }

    /** UP, DOWN (answered, not ready) or UNREACHABLE (no answer); {@code detail} is the answer, cut short. */
    public record Health(String status, String detail) {
    }

    private final DashboardProperties properties;
    private final HttpClient client;

    public HealthProbe(DashboardProperties properties) {
        this.properties = properties;
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public Health check(String id, Env env) {
        var request = HttpRequest.newBuilder().timeout(properties.timeouts().health()).GET();
        if (env == Env.LOCAL) {
            request.uri(URI.create(properties.localEntry() + properties.healthPath()));
        } else {
            request.uri(URI.create(properties.k3dGateway() + properties.healthPath())).header("Host", id + ".localhost");
        }
        try {
            var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            var body = response.body() == null ? "" : response.body();
            var shown = body.length() > 500 ? body.substring(0, 500) + "…" : body;
            var up = response.statusCode() == 200 && body.replace(" ", "").contains("\"status\":\"UP\"");
            return new Health(up ? "UP" : "DOWN", response.statusCode() + " " + shown);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Health("UNREACHABLE", "interrupted");
        } catch (Exception e) {
            return new Health("UNREACHABLE", e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()));
        }
    }
}
