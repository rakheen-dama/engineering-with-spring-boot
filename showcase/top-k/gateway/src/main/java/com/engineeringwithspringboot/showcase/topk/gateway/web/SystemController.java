package com.engineeringwithspringboot.showcase.topk.gateway.web;

import com.engineeringwithspringboot.showcase.topk.gateway.GatewayProperties;
import io.swagger.v3.oas.annotations.Operation;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

/**
 * What the UI and {@code run.sh} read about the system, whoever asks: what it is ({@code /api/meta}) and whether
 * every service is ready ({@code /api/system/health}, this gateway's own readiness included). Only UP or DOWN per
 * service; their actuators are never routed.
 */
@RestController
class SystemController {

    /** @param demo the desks' screen */
    record Meta(String app, String name, String environment, String jaegerUrl, String lessonUrl, String apiDocs,
                boolean demo, boolean countingRoom) {
    }

    record Health(String status, Map<String, String> services) {
    }

    static final String HEALTH = "/api/system/health";

    private final GatewayProperties properties;
    private final HealthEndpoint own;
    private final RestClient probe = RestClient.builder()
            .requestFactory(ClientHttpRequestFactoryBuilder.jdk().build(HttpClientSettings.defaults()
                    .withConnectTimeout(Duration.ofSeconds(1)).withReadTimeout(Duration.ofSeconds(1))))
            .build();

    SystemController(GatewayProperties properties, HealthEndpoint own) {
        this.properties = properties;
        this.own = own;
    }

    @Operation(summary = "The app, its environment, and where its traces are")
    @GetMapping("/api/meta")
    Meta meta() {
        return new Meta("top-k", "Dueslip", properties.environment(), properties.jaegerUrl(),
                properties.lessonUrl(), "/swagger-ui.html", properties.demo(), properties.countingRoom());
    }

    @Operation(summary = "Whether each service is ready (its readiness probe)")
    @GetMapping(HEALTH)
    Health health() {
        var readiness = own.healthForPath("readiness");
        var result = new LinkedHashMap<String, String>();
        result.put("gateway", readiness != null && Status.UP.equals(readiness.getStatus()) ? "UP" : "DOWN");
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var checks = new LinkedHashMap<String, CompletableFuture<String>>();
            properties.services().forEach((name, service) ->
                    checks.put(name, CompletableFuture.supplyAsync(() -> ready(service.healthUrl()), executor)));
            properties.unrouted().forEach((name, healthUrl) ->
                    checks.put(name, CompletableFuture.supplyAsync(() -> ready(healthUrl), executor)));
            checks.forEach((name, check) -> result.put(name, check.join()));
        }
        var up = result.values().stream().allMatch("UP"::equals);
        return new Health(up ? "UP" : "DEGRADED", result);
    }

    private String ready(URI healthUrl) {
        try {
            probe.get().uri(healthUrl.resolve("/actuator/health/readiness")).retrieve().toBodilessEntity();
            return "UP";
        } catch (RuntimeException e) {
            return "DOWN";
        }
    }
}
