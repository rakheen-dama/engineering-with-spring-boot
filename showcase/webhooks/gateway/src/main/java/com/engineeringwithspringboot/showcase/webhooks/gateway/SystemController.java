package com.engineeringwithspringboot.showcase.webhooks.gateway;

import io.swagger.v3.oas.annotations.Operation;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

/**
 * What the UI and {@code run.sh} read about the system: who it is ({@code /api/meta}) and whether every service is
 * ready ({@code /api/system/health}, from each one's readiness probe on its management port). The services' own actuator endpoints are
 * never routed; this answers only UP/DOWN per service.
 */
@RestController
class SystemController {

    record Meta(String app, String environment, String jaegerUrl, String lessonUrl, String apiDocs,
                boolean demoMerchant, List<String> accounts) {
    }

    record Health(String status, Map<String, String> services) {
    }

    private final GatewayProperties properties;
    private final RestClient probe = RestClient.builder()
            .requestFactory(ClientHttpRequestFactoryBuilder.jdk().build(HttpClientSettings.defaults()
                    .withConnectTimeout(Duration.ofSeconds(1)).withReadTimeout(Duration.ofSeconds(2))))
            .build();

    SystemController(GatewayProperties properties) {
        this.properties = properties;
    }

    @Operation(summary = "The app, its environment, and where its traces are")
    @GetMapping("/api/meta")
    Meta meta() {
        return new Meta("webhooks", properties.environment(), properties.jaegerUrl(), properties.lessonUrl(),
                "/swagger-ui.html", properties.services().demoMerchantUri() != null, List.of("acct_demo", "acct_other"));
    }

    @Operation(summary = "Whether each service is ready (its readiness probe)")
    @GetMapping("/api/system/health")
    Health health() {
        var health = properties.health();
        var services = new LinkedHashMap<String, URI>();
        services.put("orders-service", health.orders());
        services.put("subscription-service", health.subscriptions());
        services.put("delivery-service", health.delivery());
        if (properties.services().demoMerchantUri() != null) {
            services.put("merchant-app", health.demoMerchantUri());
        }
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var checks = new LinkedHashMap<String, CompletableFuture<String>>();
            services.forEach((name, uri) -> checks.put(name, CompletableFuture.supplyAsync(() -> ready(uri), executor)));
            var result = new LinkedHashMap<String, String>();
            checks.forEach((name, check) -> result.put(name, check.join()));
            var up = result.values().stream().allMatch("UP"::equals);
            return new Health(up ? "UP" : "DEGRADED", result);
        }
    }

    private String ready(URI service) {
        try {
            probe.get().uri(service.resolve("/actuator/health/readiness")).retrieve().toBodilessEntity();
            return "UP";
        } catch (RuntimeException e) {
            return "DOWN";
        }
    }
}
