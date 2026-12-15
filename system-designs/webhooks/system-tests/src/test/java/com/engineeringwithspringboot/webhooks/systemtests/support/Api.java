package com.engineeringwithspringboot.webhooks.systemtests.support;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A merchant, calling the system through the gateway only. */
public final class Api {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RestClient http;

    Api(URI gateway) {
        this.http = RestClient.builder().baseUrl(gateway.toString()).build();
    }

    /** Registers an endpoint; the registration (endpoint, secret, verification), or the error status. */
    public Response register(String account, String url, String... eventTypes) {
        return post("/accounts/" + account + "/endpoints", Map.of("url", url, "eventTypes", List.of(eventTypes)));
    }

    public JsonNode disable(String account, UUID endpoint) {
        return post("/accounts/" + account + "/endpoints/" + endpoint + "/disable", Map.of()).ok();
    }

    public JsonNode rotateSecret(String account, UUID endpoint) {
        return post("/accounts/" + account + "/endpoints/" + endpoint + "/rotate-secret", Map.of()).ok();
    }

    public UUID createOrder(String account, long amountCents) {
        return UUID.fromString(createOrderResponse(account, amountCents).ok().get("id").asString());
    }

    public Response createOrderResponse(String account, long amountCents) {
        return post("/accounts/" + account + "/orders", Map.of("amountCents", amountCents));
    }

    /** POST an order with this exact body. */
    public Response createOrderResponse(String account, Map<String, Object> body) {
        return post("/accounts/" + account + "/orders", body);
    }

    public void pay(String account, UUID order) {
        post("/accounts/" + account + "/orders/" + order + "/pay", Map.of()).ok();
    }

    public void ship(String account, UUID order) {
        post("/accounts/" + account + "/orders/" + order + "/ship", Map.of()).ok();
    }

    public List<UUID> orders(String account) {
        return get("/accounts/" + account + "/orders").valueStream()
                .map(o -> UUID.fromString(o.get("id").asString())).toList();
    }

    /** The delivery log of one endpoint, newest first. */
    public List<JsonNode> deliveries(String account, UUID endpoint) {
        return get("/accounts/" + account + "/deliveries?endpointId=" + endpoint).valueStream().toList();
    }

    /** The delivery log as the merchant's browser would receive it. */
    public String deliveriesRaw(String account) {
        return http.get().uri("/accounts/" + account + "/deliveries").retrieve().body(String.class);
    }

    public int replay(String account, long delivery) {
        return post("/accounts/" + account + "/deliveries/" + delivery + "/replay", Map.of()).status();
    }

    private JsonNode get(String path) {
        return JSON.readTree(http.get().uri(path).retrieve().body(String.class));
    }

    private Response post(String path, Object body) {
        return http.post().uri(path).contentType(MediaType.APPLICATION_JSON).body(JSON.writeValueAsString(body))
                .exchange((request, response) -> {
                    var text = new String(response.getBody().readAllBytes());
                    return new Response(response.getStatusCode().value(), text.isBlank() ? null : JSON.readTree(text),
                            "POST " + request.getURI() + " -> " + response.getHeaders());
                });
    }

    /** @param exchange the request and the response headers, so that a failure says where it came from */
    public record Response(int status, JsonNode body, String exchange) {

        public JsonNode ok() {
            if (status / 100 != 2) {
                throw new AssertionError("HTTP " + status + ": " + body + " (" + exchange + ")");
            }
            return body;
        }
    }
}
