package com.engineeringwithspringboot.apidesign.support;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.env.Environment;

/**
 * Access tokens from the test Keycloak, by direct grant (username + password; fine for a test realm, not for a
 * real app). Every realm user's password is {@code password}. Tokens live 5 minutes; this refetches after 4.
 */
public class Tokens {

    private record Cached(String token, Instant fetched) {
    }

    private final Environment env;
    private final HttpClient http = HttpClient.newHttpClient();
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    public Tokens(Environment env) {
        this.env = env;
    }

    public String of(String username) {
        return cache.compute(username, (user, cached) -> cached != null
                && cached.fetched().isAfter(Instant.now().minus(Duration.ofMinutes(4))) ? cached
                : new Cached(fetch(user), Instant.now())).token();
    }

    /** A token nobody else holds yet: for tests that need a fresh one (episode 10). */
    public String fresh(String username) {
        return fetch(username);
    }

    public String[] bearer(String username) {
        return Api.bearer(of(username));
    }

    private String fetch(String username) {
        var issuer = env.getRequiredProperty("spring.security.oauth2.resourceserver.jwt.issuer-uri");
        var form = "grant_type=password&client_id=ticketing-app&username=%s&password=password"
                .formatted(URLEncoder.encode(username, StandardCharsets.UTF_8));
        var request = HttpRequest.newBuilder(URI.create(issuer + "/protocol/openid-connect/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("Keycloak refused " + username + ": " + response.body());
            }
            return Api.JSON.readTree(response.body()).get("access_token").asString();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
