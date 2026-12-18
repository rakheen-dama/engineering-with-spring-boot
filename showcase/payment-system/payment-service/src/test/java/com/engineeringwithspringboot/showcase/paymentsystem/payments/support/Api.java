package com.engineeringwithspringboot.showcase.paymentsystem.payments.support;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The service as its callers reach it: the gateway, on behalf of a merchant, and reconciliation-service. */
public final class Api {

    public static final String GATEWAY = "test-token-gateway_to_payments_token";
    public static final String RECONCILIATION = "test-token-reconciliation_to_payments_token";

    private static final JsonMapper JSON = new JsonMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    public record Reply(int status, JsonNode json, String text) {

        public String get(String pointer) {
            var node = json.at(pointer);
            return node.isNull() || node.isMissingNode() ? null : node.asString();
        }
    }

    private final int port;

    public Api(int port) {
        this.port = port;
    }

    public Reply create(String merchant, long amount) {
        return post("/v1/payment-intents", merchant, "{\"amount\":" + amount + ",\"currency\":\"usd\"}", null);
    }

    /** The new payment's id. */
    public String newPayment(String merchant) {
        return create(merchant, 2499).get("/id");
    }

    public Reply charge(String merchant, String payment, String token, String key) {
        return post("/v1/payment-intents/" + payment + "/transactions", merchant, "{\"paymentMethod\":\"" + token + "\"}", key);
    }

    public Reply cancel(String merchant, String payment) {
        return post("/v1/payment-intents/" + payment + "/cancel", merchant, null, null);
    }

    public Reply payment(String merchant, String payment) {
        return get("/v1/payment-intents/" + payment, merchant);
    }

    public Reply get(String path, String merchant) {
        return send("GET", path, GATEWAY, merchant, null, Map.of());
    }

    public Reply post(String path, String merchant, String body, String key) {
        return send("POST", path, GATEWAY, merchant, body, key == null ? Map.of() : Map.of("Idempotency-Key", key));
    }

    public Reply resolve(String transaction, String body) {
        return send("POST", "/internal/transactions/" + transaction + "/resolution", RECONCILIATION, null, body, Map.of());
    }

    public Reply transaction(String transaction) {
        return send("GET", "/internal/transactions/" + transaction, RECONCILIATION, null, null, Map.of());
    }

    public Reply send(String method, String path, String token, String merchant, String body, Map<String, String> headers) {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30)).header("X-Caller-Token", token)
                .method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        if (merchant != null) {
            request.header("X-Merchant-Id", merchant);
        }
        headers.forEach(request::header);
        try {
            var response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
            var text = response.body();
            return new Reply(response.statusCode(), text.startsWith("{") ? JSON.readTree(text) : JSON.createObjectNode(), text);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
