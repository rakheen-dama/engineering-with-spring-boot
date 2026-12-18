package com.engineeringwithspringboot.showcase.digitalwallet.funding.support;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** funding-service as the gateway calls it. */
public final class Api {

    public static final String GATEWAY = "test-token-from-the-gateway";
    public static final String SECRET = "whsec_test";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public record Reply(int status, JsonNode body) {

        public String text(String field) {
            return body.path(field).isNull() ? null : body.path(field).asString();
        }

        public List<String> steps() {
            return body.required("steps").valueStream().map(s -> s.required("step").asString()).toList();
        }

        public List<String> facts() {
            return body.required("facts").valueStream().map(f -> f.required("key").asString()).toList();
        }
    }

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final String base;
    private final String traceparent;

    public Api(int port) {
        this("http://127.0.0.1:" + port, null);
    }

    private Api(String base, String traceparent) {
        this.base = base;
        this.traceparent = traceparent;
    }

    /** The same, in this trace. */
    public Api traced(String traceparent) {
        return new Api(base, traceparent);
    }

    public Reply get(String userId, String path) {
        return send(request(path).header("X-User-Id", userId).GET());
    }

    public Reply post(String userId, String key, String path, String body) {
        var request = request(path).header("X-User-Id", userId).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return send(request);
    }

    public Reply topUp(Person person, String key, long amount) {
        return post(person.userId(), key, "/api/top-ups", body(person.card(), amount));
    }

    public Reply cashOut(Person person, String key, long amount) {
        return post(person.userId(), key, "/api/cash-outs", body(person.bank(), amount));
    }

    public static String body(String method, long amount) {
        return "{\"paymentMethodId\":\"" + method + "\",\"amount\":" + amount + "}";
    }

    /** A signed event, with an id of its own. */
    public Reply event(String type, String reference) {
        return event(Ids.next("evt_"), type, reference);
    }

    public Reply event(String id, String type, String reference) {
        var body = eventBody(id, type, reference);
        return webhook(sign(SECRET, Instant.now().getEpochSecond(), body), body);
    }

    public static String eventBody(String id, String type, String reference) {
        return """
                {"id":"%s","type":"%s","created":1797602606,"data":{"object":{"id":"po_0123456789abcdefABCDEFgh",                "reference":"%s","amount":2000,"status":"paid"}}}""".formatted(id, type, reference);
    }

    public static String sign(String secret, long time, String body) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(UTF_8), "HmacSHA256"));
            return "t=" + time + ",v1=" + HexFormat.of().formatHex(mac.doFinal((time + "." + body).getBytes(UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public Reply webhook(String signature, String body) {
        var request = request("/webhooks/payments").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (signature != null) {
            request.header("Network-Signature", signature);
        }
        return send(request);
    }

    private HttpRequest.Builder request(String path) {
        var request = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(30))
                .header("X-Caller-Token", GATEWAY);
        return traceparent == null ? request : request.header("traceparent", traceparent);
    }

    private Reply send(HttpRequest.Builder request) {
        try {
            var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            return new Reply(response.statusCode(), response.body().isEmpty() ? null : JSON.readTree(response.body()));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
