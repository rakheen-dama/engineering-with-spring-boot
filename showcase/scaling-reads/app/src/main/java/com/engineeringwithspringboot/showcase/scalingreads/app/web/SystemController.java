package com.engineeringwithspringboot.showcase.scalingreads.app.web;

import com.engineeringwithspringboot.showcase.scalingreads.app.ThistlewickProperties;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Copies;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.RedisGate;
import io.swagger.v3.oas.annotations.Operation;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

/**
 * What the UI and {@code run.sh} read about the system: who it is ({@code /api/meta}) and how its parts are
 * ({@code /api/system/health}). The cache is listed, and is never the reason for a {@code DEGRADED}: without it the shop
 * is slower, not broken. The actuator itself stays on the management port.
 */
@RestController
class SystemController {

    record Meta(String app, String environment, String jaegerUrl, String lessonUrl, String apiDocs, boolean demoVisitors,
                List<String> shoppers, int copies, long cacheSeconds) {
    }

    record Health(String status, Map<String, String> services) {
    }

    private final ThistlewickProperties properties;
    private final HealthEndpoint health;
    private final RedisGate gate;
    private final RestClient probe = RestClient.builder()
            .requestFactory(ClientHttpRequestFactoryBuilder.jdk().build(HttpClientSettings.defaults()
                    .withConnectTimeout(Duration.ofSeconds(1)).withReadTimeout(Duration.ofSeconds(2))))
            .build();

    SystemController(ThistlewickProperties properties, HealthEndpoint health, RedisGate gate) {
        this.properties = properties;
        this.health = health;
        this.gate = gate;
    }

    @Operation(summary = "The app, its environment, and where its traces are")
    @GetMapping("/api/meta")
    Meta meta() {
        return new Meta("scaling-reads", properties.environment(), properties.jaegerUrl(), properties.lessonUrl(),
                "/swagger-ui.html", properties.demoVisitors(), List.of("alice", "bob", "carol"), Copies.COUNT,
                properties.cacheTtl().toSeconds());
    }

    @Operation(summary = "How each part is: UP or DOWN; the cache UP or AWAY")
    @GetMapping("/api/system/health")
    Health health() {
        var services = new LinkedHashMap<String, String>();
        services.put("app", up("traffic"));
        services.put("database", up("db"));
        if (properties.demoVisitors()) {
            services.put("visitors", visitors());
        }
        var status = services.values().stream().allMatch("UP"::equals) ? "UP" : "DEGRADED";
        services.put("cache", gate.isOpen() ? "UP" : "AWAY");
        return new Health(status, services);
    }

    private String up(String path) {
        var part = health.healthForPath(path);
        return part != null && Status.UP.equals(part.getStatus()) ? "UP" : "DOWN";
    }

    private String visitors() {
        try {
            probe.get().uri(properties.visitorsHealthUrl().resolve("/actuator/health/readiness")).retrieve().toBodilessEntity();
            return "UP";
        } catch (RuntimeException e) {
            return "DOWN";
        }
    }
}
