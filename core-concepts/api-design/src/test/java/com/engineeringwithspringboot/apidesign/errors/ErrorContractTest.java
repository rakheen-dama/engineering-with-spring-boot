package com.engineeringwithspringboot.apidesign.errors;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apidesign.ApiDesignTest;
import com.engineeringwithspringboot.apidesign.support.Api;
import com.engineeringwithspringboot.apidesign.support.Tokens;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 6: every failure, whoever raised it, is {@code application/problem+json} with the right 4xx/5xx status,
 * a stable machine-readable {@code code}, and nothing about our internals. Fourteen ways to fail, one shape.
 */
@ApiDesignTest
public abstract class ErrorContractTest {

    @Autowired Api api;
    @Autowired Tokens tokens;

    protected abstract String style();

    record Case(String name, String method, String path, String body, int status, String code, String... headers) {
    }

    List<Case> cases() {
        var alice = "Bearer " + tokens.of("alice");
        return List.of(
                // Signed in: without credentials, deny-by-default answers 401 before any route is looked up.
                new Case("unknown route", "GET", "/nope", null, 404, "NOT_FOUND", "Authorization", alice),
                new Case("wrong method", "DELETE", "/events", null, 405, "METHOD_NOT_ALLOWED", "Authorization", alice),
                new Case("malformed JSON", "POST", "/events/1/bookings", "{oops", 400, "MALFORMED_BODY",
                        "Authorization", alice),
                new Case("invalid field", "POST", "/events/1/bookings", "{\"section\":\"VIP\",\"quantity\":0}", 400,
                        "VALIDATION_FAILED", "Authorization", alice),
                new Case("unknown event", "GET", "/events/999999", null, 404, "EVENT_NOT_FOUND"),
                new Case("sold out", "POST", "/events/1/bookings", "{\"section\":\"Nowhere\",\"quantity\":1}", 409,
                        "SEAT_UNAVAILABLE", "Authorization", alice, "Idempotency-Key", UUID.randomUUID().toString()),
                new Case("no credentials", "GET", "/bookings", null, 401, "UNAUTHENTICATED"),
                new Case("bad token", "GET", "/bookings", null, 401, "UNAUTHENTICATED", "Authorization", "Bearer nonsense"),
                new Case("wrong media type", "POST", "/events/1/bookings", "section=VIP", 415, "UNSUPPORTED_MEDIA_TYPE",
                        "Authorization", alice, "Content-Type", "text/plain"),
                new Case("unknown strategy", "GET", "/events?strategy=bogus", null, 400, "UNKNOWN_STRATEGY"),
                new Case("wrong parameter type", "GET", "/events/abc", null, 400, "INVALID_PARAMETER"),
                new Case("unknown API version", "GET", "/tickets/1", null, 400, "UNSUPPORTED_API_VERSION", "API-Version", "9"),
                new Case("wrong role", "POST", "/internal/seats/check", "{\"eventId\":1,\"ticketIds\":[1]}", 403,
                        "FORBIDDEN", "Authorization", alice),
                new Case("server bug", "GET", "/test/boom", null, 500, "INTERNAL_ERROR", "Authorization", alice));
    }

    @Test
    void everyFailureIsAProblemDetailWithAStableCode() {
        var broken = new ArrayList<String>();
        var cases = cases();
        for (var c : cases) {
            var path = c.path() + (c.path().contains("?") ? "&" : "?") + "errors=" + style();
            var response = api.send(c.method(), path, c.body(), java.time.Duration.ofSeconds(10), c.headers());
            var problems = new ArrayList<String>();
            if (response.status() != c.status()) problems.add("status " + response.status());
            if (response.contentType() == null || !response.contentType().startsWith("application/problem+json")) {
                problems.add("content type " + response.contentType());
            }
            var text = response.text();
            var json = text.isBlank() ? null : response.json();
            if (json == null || !json.has("code") || !c.code().equals(json.get("code").asString())) problems.add("no code " + c.code());
            if (json != null && json.has("status") && json.get("status").asInt() != response.status()) problems.add("body status differs");
            for (var leak : List.of("Exception", "java.", "org.springframework", "com.engineeringwithspringboot")) {
                if (text.contains(leak)) problems.add("leaks '" + leak + "'");
            }
            if (!problems.isEmpty()) broken.add("%s -> %s %s: %s".formatted(c.name(), response.status(), text, problems));
        }

        assertThat(broken).as("%d of %d failures not in the agreed shape", broken.size(), cases.size()).isEmpty();
    }
}
