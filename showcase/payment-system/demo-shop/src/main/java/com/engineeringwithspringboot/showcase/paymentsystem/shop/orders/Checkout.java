package com.engineeringwithspringboot.showcase.paymentsystem.shop.orders;

import com.engineeringwithspringboot.showcase.paymentsystem.shop.ShopProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.copperbell.Copperbell;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.copperbell.Copperbell.Answer;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.support.Ids;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.support.Refused;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.support.Refused.Code;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** Selling a mug: create the payment intent, charge it with the customer's token, and find out when we weren't told. */
@Service
public class Checkout {

    private final Orders orders;
    private final Copperbell copperbell;
    private final ShopProperties properties;
    private final JsonMapper json;

    Checkout(Orders orders, Copperbell copperbell, ShopProperties properties, JsonMapper json) {
        this.orders = orders;
        this.copperbell = copperbell;
        this.properties = properties;
        this.json = json;
    }

    public Order newOrder() {
        var intent = new LinkedHashMap<String, Object>();
        intent.put("amount", properties.price());
        intent.put("currency", properties.currency());
        intent.put("description", "One mug");
        var created = copperbell.post("/v1/payment-intents", UUID.randomUUID().toString(), json.writeValueAsBytes(intent))
                .filter(answer -> answer.status() == 201 && answer.text("id") != null)
                .orElseThrow(() -> new Refused(Code.COPPERBELL_UNAVAILABLE, "payments aren't available right now"));
        var order = new Order(Ids.next("ord_"), created.text("id"), properties.price(), properties.currency(),
                "awaiting_card", null);
        orders.create(order);
        return order;
    }

    /**
     * The charge is in the database before it is sent, so if this process dies waiting, the order says "processing" and
     * {@link #order} finds out. Sent again with the same key, Copperbell answers with the same attempt.
     */
    public Order pay(String id, String token, String key) {
        var paymentIntent = orders.get(id).paymentIntent();
        var path = "/v1/payment-intents/" + paymentIntent + "/transactions";
        var body = json.writeValueAsString(Map.of("paymentMethod", token));
        long charge = orders.startCharge(id, key, path, body);
        var answer = copperbell.post(path, key, body.getBytes(StandardCharsets.UTF_8));
        orders.endCharge(charge, answer.map(Answer::status).orElse(null));
        answer.ifPresent(a -> apply(paymentIntent, key, a));
        return orders.get(id);
    }

    /** No answer, or a 5xx: the order stays "processing", since the charge may have gone through. */
    private void apply(String paymentIntent, String key, Answer answer) {
        if (answer.status() == 201) {
            switch (answer.text("status")) {
                case "succeeded" -> orders.paid(paymentIntent);
                case "failed" -> orders.declined(paymentIntent, key, answer.text("declineCode"));
                case null, default -> { }                                  // unknown: Copperbell is finding out too
            }
        } else if ("payment-not-awaiting-card".equals(answer.text("code"))) {
            switch (answer.text("paymentStatus")) {
                case "succeeded" -> orders.paid(paymentIntent);
                case "canceled" -> {
                    orders.declined(paymentIntent, key, "canceled");
                    throw new Refused(Code.ORDER_NOT_PAYABLE, "this order was canceled");
                }
                case null, default -> { }                                  // another charge of it is under way
            }
        } else if (answer.status() >= 400 && answer.status() < 500
                && !"idempotency-key-in-use".equals(answer.text("code"))) {
            orders.awaitingCard(paymentIntent, key);       // refused before anything was charged: no card was declined
        }
    }

    /** The order now. While it is processing, webhooks may be late or lost, so Copperbell is asked too. */
    public Order order(String id) {
        var order = orders.get(id);
        var attempt = orders.attemptToAskAbout(id, properties.timeout().plus(Duration.ofSeconds(5)));
        if (attempt.isEmpty()) {
            return order;
        }
        copperbell.get("/v1/payment-intents/" + order.paymentIntent()).filter(answer -> answer.status() == 200)
                .ifPresent(intent -> learn(order.paymentIntent(), attempt.get(), intent));
        return orders.get(id);
    }

    private void learn(String paymentIntent, String attempt, Answer intent) {
        switch (intent.text("status")) {
            case "succeeded" -> orders.paid(paymentIntent);
            case "canceled" -> orders.declined(paymentIntent, attempt, "canceled");
            case "requires_payment_method" -> Optional.ofNullable(intent.text("lastError")).ifPresentOrElse(
                    code -> orders.declined(paymentIntent, attempt, code),
                    () -> orders.awaitingCard(paymentIntent, attempt));
            case null, default -> { }                                      // still processing
        }
    }
}
