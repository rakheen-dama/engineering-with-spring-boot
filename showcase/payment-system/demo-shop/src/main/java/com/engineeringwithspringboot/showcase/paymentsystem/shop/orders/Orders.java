package com.engineeringwithspringboot.showcase.paymentsystem.shop.orders;

import com.engineeringwithspringboot.showcase.paymentsystem.shop.support.NotFound;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.support.Refused;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.support.Refused.Code;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orders, and the charges sent for them. The outcome of an attempt can arrive three ways, in any order: as the answer to
 * the charge, by webhook, or by asking. Each is written by a conditional update, so paid stays paid and an attempt's
 * outcome never lands on a later attempt.
 */
@Repository
public class Orders {

    private static final String COLUMNS = "id, payment_intent, amount, currency, status, decline_code";

    private final JdbcClient jdbc;

    Orders(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void create(Order order) {
        jdbc.sql("INSERT INTO orders (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?)")
                .params(order.id(), order.paymentIntent(), order.amount(), order.currency(), order.status(), null).update();
    }

    Order get(String id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM orders WHERE id = ?").param(id).query(Order.class).optional()
                .orElseThrow(() -> new NotFound("no such order"));
    }

    /**
     * Notes the charge before it is sent, and returns its number. A new key starts a new attempt, if the order can be
     * paid; a key this order was charged with before sends that attempt again, whatever has become of it.
     */
    @Transactional
    long startCharge(String id, String key, String path, String body) {
        var order = jdbc.sql("SELECT " + COLUMNS + " FROM orders WHERE id = ? FOR UPDATE").param(id).query(Order.class)
                .optional().orElseThrow(() -> new NotFound("no such order"));
        if (!sentBefore(order, key)) {
            if (!order.status().equals("awaiting_card") && !order.status().equals("declined")) {
                throw new Refused(Code.ORDER_NOT_PAYABLE, "this order is " + order.status());
            }
            jdbc.sql("""
                    UPDATE orders SET status = 'processing', decline_code = NULL, attempt_key = ?, attempt_started = now()
                    WHERE id = ?""").params(key, id).update();
        }
        return jdbc.sql("""
                INSERT INTO charges (payment_intent, method, path, idempotency_key, body) VALUES (?, 'POST', ?, ?, ?)
                RETURNING id""").params(order.paymentIntent(), path, key, body).query(Long.class).single();
    }

    private boolean sentBefore(Order order, String key) {
        return jdbc.sql("SELECT EXISTS (SELECT FROM charges WHERE payment_intent = ? AND idempotency_key = ?)")
                .params(order.paymentIntent(), key).query(Boolean.class).single();
    }

    void endCharge(long charge, Integer answer) {
        jdbc.sql("UPDATE charges SET ended_at = now(), answer = ? WHERE id = ?").params(answer, charge).update();
    }

    /** Paid is final, whoever says so and whichever attempt it was. */
    public void paid(String paymentIntent) {
        jdbc.sql("UPDATE orders SET status = 'paid', decline_code = NULL WHERE payment_intent = ?").param(paymentIntent)
                .update();
    }

    /** The attempt with this key failed, unless something else has been learnt or another attempt begun since. */
    void declined(String paymentIntent, String attemptKey, String declineCode) {
        settle(paymentIntent, attemptKey, "declined", declineCode);
    }

    /** The attempt with this key never reached Copperbell, or was turned down there before any card was charged. */
    void awaitingCard(String paymentIntent, String attemptKey) {
        settle(paymentIntent, attemptKey, "awaiting_card", null);
    }

    private void settle(String paymentIntent, String attemptKey, String status, String declineCode) {
        jdbc.sql("""
                UPDATE orders SET status = ?, decline_code = ?
                WHERE payment_intent = ? AND attempt_key = ? AND status = 'processing'""")
                .params(status, declineCode, paymentIntent, attemptKey).update();
    }

    /**
     * A failure Copperbell committed {@code at} that second. Webhooks come in any order and don't name the attempt, so
     * one from before the latest attempt began is about an earlier one, and old news. In the very second it began, it can
     * be either's, unless there was no earlier one: then it decides nothing, and {@code Checkout.order} asks.
     */
    public void declinedAt(String paymentIntent, Instant at, String declineCode) {
        jdbc.sql("""
                UPDATE orders o SET status = 'declined', decline_code = :code
                WHERE payment_intent = :intent AND status = 'processing'
                  AND (attempt_started <= :at OR date_trunc('second', attempt_started) = :at AND NOT EXISTS (
                      SELECT FROM charges c WHERE c.payment_intent = o.payment_intent AND c.idempotency_key <> o.attempt_key))""")
                .param("code", declineCode).param("intent", paymentIntent).param("at", at.atOffset(ZoneOffset.UTC)).update();
    }

    /** The key of the attempt whose outcome is worth asking for: processing, and no charge of ours still under way. */
    Optional<String> attemptToAskAbout(String id, Duration longestCall) {
        return jdbc.sql("""
                SELECT attempt_key FROM orders o
                WHERE id = ? AND status = 'processing' AND NOT EXISTS (
                    SELECT FROM charges c WHERE c.payment_intent = o.payment_intent AND c.ended_at IS NULL
                                            AND c.at > now() - ? * interval '1 millisecond')""")
                .params(id, longestCall.toMillis()).query(String.class).optional();
    }
}
