package com.engineeringwithspringboot.paymentsystem.merchant;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.HttpStatusCodeException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The shop: its checkout page and the two calls the page makes to the shop's own server. Creating a checkout creates
 * a PaymentIntent (server to payment system, with the secret key). Paying sends this server either a card-vault token
 * (hosted or encrypted fields: the card went from the iframe to the payment system) or, with {@code merchant-server}
 * ❌, the card itself, which this server forwards.
 */
@RestController
class ShopController {

    private final ApiClient api;
    private final Recorder recorder;
    private final MerchantProperties properties;
    private final JsonMapper json;

    ShopController(ApiClient api, Recorder recorder, MerchantProperties properties, JsonMapper json) {
        this.api = api;
        this.recorder = recorder;
        this.properties = properties;
        this.json = json;
    }

    @GetMapping({"/", "/checkout"})
    ResponseEntity<byte[]> page() throws IOException {
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML)
                .body(new ClassPathResource("merchant/checkout.html").getContentAsByteArray());
    }

    /** A new order: the page gets the intent's id, and what it needs to show the card fields. */
    @PostMapping("/checkout/sessions")
    Map<String, Object> checkout() {
        var intent = api.post("/v1/payment-intents", json.writeValueAsString(Map.of("amount", properties.price(),
                "currency", properties.currency(), "description", "Demo mug")), UUID.randomUUID().toString());
        var session = new LinkedHashMap<String, Object>();
        session.put("paymentIntent", intent.path("id").asString());
        session.put("amount", properties.price());
        session.put("currency", properties.currency());
        session.put("checkout", switch (properties.checkout()) {
            case MERCHANT_SERVER -> "merchant-server";
            case HOSTED_FIELDS -> "hosted-fields";
            case ENCRYPTED_FIELDS -> "encrypted-fields";
        });
        session.put("publishableKey", properties.publishableKey());
        session.put("elementsUrl", properties.publicGatewayUrl() + "/v1/elements/card.html");
        return session;
    }

    /** {@code idempotencyKey}: made by the page once per payment attempt, and sent again if it resends the attempt. */
    record Pay(String paymentIntent, String token, JsonNode card, String idempotencyKey) {
    }

    /**
     * Pays the order, with the page's idempotency key: a resent attempt (its response was lost) gets the first
     * result rather than a refusal. The raw body is recorded first, as any server's request log would keep it.
     */
    @PostMapping("/pay")
    ResponseEntity<JsonNode> pay(@RequestBody String body) {
        recorder.received("/pay", body);
        var pay = json.readValue(body, Pay.class);
        var charge = new LinkedHashMap<String, Object>();
        charge.put("type", "charge");
        if (pay.token() != null) {
            charge.put("paymentMethod", pay.token());
        } else {
            charge.put("card", pay.card());            // ❌ merchant-server: the card passes through this server
        }
        try {
            return ResponseEntity.ok(api.post("/v1/payment-intents/" + pay.paymentIntent() + "/transactions",
                    json.writeValueAsString(charge),
                    pay.idempotencyKey() != null ? pay.idempotencyKey() : UUID.randomUUID().toString()));
        } catch (HttpStatusCodeException e) {
            return ResponseEntity.status(e.getStatusCode()).body(e.getResponseBodyAs(JsonNode.class));
        }
    }

    @GetMapping("/orders/{paymentIntent}")
    JsonNode order(@org.springframework.web.bind.annotation.PathVariable String paymentIntent) {
        return api.get("/v1/payment-intents/" + paymentIntent);
    }
}
