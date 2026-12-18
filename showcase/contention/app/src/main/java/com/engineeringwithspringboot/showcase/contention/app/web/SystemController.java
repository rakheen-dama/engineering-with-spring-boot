package com.engineeringwithspringboot.showcase.contention.app.web;

import com.engineeringwithspringboot.showcase.contention.app.FrontrowProperties;
import com.engineeringwithspringboot.showcase.contention.app.limits.CustomerLimit;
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
 * What the UI and {@code run.sh} read about the system: who it is ({@code /api/meta}) and whether it is ready
 * ({@code /api/system/health}: this app's own readiness, and the demo crowd's where there is one). Only UP or DOWN
 * per service; the actuator itself stays on the management port.
 */
@RestController
class SystemController {

    record Meta(String app, String environment, String jaegerUrl, String lessonUrl, String apiDocs, boolean demoCrowd,
                List<String> buyers, int limit, long holdSeconds) {
    }

    record Health(String status, Map<String, String> services) {
    }

    private final FrontrowProperties properties;
    private final HealthEndpoint health;
    private final RestClient probe = RestClient.builder()
            .requestFactory(ClientHttpRequestFactoryBuilder.jdk().build(HttpClientSettings.defaults()
                    .withConnectTimeout(Duration.ofSeconds(1)).withReadTimeout(Duration.ofSeconds(2))))
            .build();

    SystemController(FrontrowProperties properties, HealthEndpoint health) {
        this.properties = properties;
        this.health = health;
    }

    @Operation(summary = "The app, its environment, and where its traces are")
    @GetMapping("/api/meta")
    Meta meta() {
        return new Meta("contention", properties.environment(), properties.jaegerUrl(), properties.lessonUrl(),
                "/swagger-ui.html", properties.demoCrowd(), List.of("alice", "bob", "carol", "dave"),
                CustomerLimit.MAX, properties.holdTtl().toSeconds());
    }

    @Operation(summary = "Whether each service is ready (its readiness probe)")
    @GetMapping("/api/system/health")
    Health health() {
        var services = new LinkedHashMap<String, String>();
        var own = health.healthForPath("readiness");
        services.put("app", own != null && Status.UP.equals(own.getStatus()) ? "UP" : "DOWN");
        if (properties.demoCrowd()) {
            services.put("crowd", crowd());
        }
        var up = services.values().stream().allMatch("UP"::equals);
        return new Health(up ? "UP" : "DEGRADED", services);
    }

    private String crowd() {
        try {
            probe.get().uri(properties.crowdHealthUrl().resolve("/actuator/health/readiness")).retrieve().toBodilessEntity();
            return "UP";
        } catch (RuntimeException e) {
            return "DOWN";
        }
    }
}
