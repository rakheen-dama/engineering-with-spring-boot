package com.engineeringwithspringboot.paymentsystem.systemtests.support;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import tools.jackson.databind.JsonNode;

/** The merchant stand-in, used the way its checkout page (in a browser) uses it, plus its admin API. */
public final class Shop {

    private final URI shop;

    public Shop(URI shop) {
        this.shop = shop;
    }

    public URI uri() {
        return shop;
    }

    /** A new order: {@code paymentIntent}, {@code checkout}, {@code publishableKey}, {@code elementsUrl}, ... */
    public JsonNode checkout() {
        return Http.post(shop.resolve("/checkout/sessions"), Map.of()).ok();
    }

    /** The page sends the card to the shop's server (merchant-server ❌). */
    public Http.Response payWithCard(String paymentIntent, String number) {
        return Http.post(shop.resolve("/pay"), Map.of("paymentIntent", paymentIntent,
                "card", Map.of("number", number, "expMonth", 12, "expYear", 2030, "cvc", "123")));
    }

    /** The page sends the token the card iframe gave it. */
    public Http.Response payWithToken(String paymentIntent, String token) {
        return Http.post(shop.resolve("/pay"), Map.of("paymentIntent", paymentIntent, "token", token));
    }

    /** The same, with the key the page made for this payment attempt (a retry of the attempt sends it again). */
    public Http.Response payWithToken(String paymentIntent, String token, String idempotencyKey) {
        return Http.post(shop.resolve("/pay"), Map.of("paymentIntent", paymentIntent, "token", token,
                "idempotencyKey", idempotencyKey));
    }

    /** Every request body the shop's server received. */
    public List<String> received() {
        return StreamSupport.stream(Http.get(shop.resolve("/admin/received")).ok().spliterator(), false)
                .map(r -> r.path("body").asString()).toList();
    }

    public List<JsonNode> webhooks() {
        return StreamSupport.stream(Http.get(shop.resolve("/admin/webhooks")).ok().spliterator(), false).toList();
    }

    public boolean webhooksRegistered() {
        return Http.get(shop.resolve("/admin/webhooks/registered")).ok().path("registered").asBoolean();
    }

    public void webhooksDown(boolean down) {
        Http.post(shop.resolve("/admin/webhooks/down?down=" + down), Map.of()).ok();
    }
}
