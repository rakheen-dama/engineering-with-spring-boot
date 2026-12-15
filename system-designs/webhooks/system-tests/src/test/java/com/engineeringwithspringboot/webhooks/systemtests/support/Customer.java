package com.engineeringwithspringboot.webhooks.systemtests.support;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The customer's application (the receiver): its hooks, what arrived, and what it booked. */
public final class Customer {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** A hook's behaviour for one event type (null: all types), {@code times} uses (null: always). */
    public record Rule(String type, String action, Integer status, Integer times, Integer retryAfter) {

        public static Rule fail(int status) {
            return new Rule(null, "fail", status, null, null);
        }

        public static Rule hold() {
            return new Rule(null, "hold", null, null, null);
        }

        public Rule forType(String eventType) {
            return new Rule(eventType, action, status, times, retryAfter);
        }

        public Rule times(int n) {
            return new Rule(type, action, status, n, retryAfter);
        }

        /** For {@code hold}: once released, answer this status instead of processing. */
        public Rule thenStatus(int s) {
            return new Rule(type, action, s, times, retryAfter);
        }
    }

    private final URI base;
    private final RestClient http;

    Customer(URI base) {
        this.base = base;
        this.http = RestClient.builder().baseUrl(base.toString()).build();
    }

    public String url(String hook) {
        return base + "/hooks/" + hook;
    }

    public int port() {
        return base.getPort();
    }

    /** Sets a hook up (and starts its log again). */
    public void configure(String hook, List<String> secrets, List<Rule> rules, boolean refuseChallenge) {
        http.put().uri("/admin/hooks/{h}", hook).contentType(MediaType.APPLICATION_JSON)
                .body(JSON.writeValueAsString(Map.of("secrets", secrets, "rules", rules,
                        "refuseChallenge", refuseChallenge)))
                .retrieve().toBodilessEntity();
    }

    public void release(String hook) {
        http.post().uri("/admin/hooks/{h}/release", hook).retrieve().toBodilessEntity();
    }

    /** Every request the hook received, oldest first, challenges included. */
    public List<JsonNode> requests(String hook) {
        return JSON.readTree(http.get().uri("/admin/hooks/{h}/requests", hook).retrieve().body(String.class))
                .valueStream().toList();
    }

    /** The webhook requests (not challenges), optionally of one event type. */
    public List<JsonNode> events(String hook, String type) {
        var events = new ArrayList<JsonNode>();
        for (var r : requests(hook)) {
            var t = r.path("type").asString(null);
            if (t != null && !t.equals("endpoint.verification") && (type == null || type.equals(t))) {
                events.add(r);
            }
        }
        return events;
    }

    /** Webhooks the hook verified and applied (not duplicates, not rejected). */
    public List<JsonNode> applied(String hook) {
        return events(hook, null).stream().filter(r -> "applied".equals(r.path("verdict").asString(null))).toList();
    }

    public JsonNode stats(String hook) {
        return JSON.readTree(http.get().uri("/admin/hooks/{h}/stats", hook).retrieve().body(String.class));
    }

    /** The order as the customer mirrors it, or null. */
    public JsonNode order(String account, UUID order) {
        return http.get().uri("/admin/accounts/{a}/orders/{o}", account, order)
                .exchange((req, res) -> res.getStatusCode().value() == 404 ? null
                        : JSON.readTree(new String(res.getBody().readAllBytes())));
    }

    public long revenueCents(String account) {
        return JSON.readTree(http.get().uri("/admin/accounts/{a}/revenue", account).retrieve().body(String.class))
                .get("cents").asLong();
    }

    /** Sends a request straight to a hook, as an attacker on the network would; returns the status. */
    public int send(String hook, Map<String, String> headers, String body) {
        return http.post().uri("/hooks/{h}", hook).contentType(MediaType.APPLICATION_JSON)
                .headers(h -> headers.forEach(h::set)).body(body)
                .exchange((req, res) -> res.getStatusCode().value());
    }
}
