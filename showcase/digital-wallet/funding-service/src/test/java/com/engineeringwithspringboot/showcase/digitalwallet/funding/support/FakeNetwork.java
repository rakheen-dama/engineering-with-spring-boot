package com.engineeringwithspringboot.showcase.digitalwallet.funding.support;

import com.sun.net.httpserver.HttpExchange;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * The payment network as contracts/openapi/network-api.yaml has it. Nothing settles by itself: the test says when, and what
 * became of it. Operations: {@code link} by token; {@code charge} and {@code payout} by payment method; {@code find} by
 * reference; {@code all} by "charges" or "payouts".
 */
public final class FakeNetwork extends Stub {

    public static final class Transfer {
        public final String id;
        public final String reference;
        public volatile long amount;
        public volatile String status = "processing";
        volatile String failureCode;

        Transfer(String id, String reference, long amount) {
            this.id = id;
            this.reference = reference;
            this.amount = amount;
        }

        Map<String, Object> json() {
            return map("id", id, "reference", reference, "amount", amount, "status", status, "failureCode", failureCode,
                    "createdAt", Instant.now().toString(), "settledAt", null, "newField", "ignored");
        }
    }

    public final List<Transfer> charges = new ArrayList<>();
    public final List<Transfer> payouts = new ArrayList<>();
    private final Map<String, Transfer> byKey = new HashMap<>();
    public volatile String last4 = null;

    public synchronized Transfer of(String reference) {
        return byKey.get(reference);
    }

    /** How it ended: succeeded, failed, paid, returned. */
    public synchronized void settle(String reference, String status) {
        var transfer = byKey.get(reference);
        transfer.failureCode = status.equals("failed") ? reference.startsWith("tu_") ? "card_declined" : "account_closed" : null;
        transfer.status = status;
    }

    /** Something the network did that we never asked for. */
    public synchronized Transfer add(String reference, long amount, String status) {
        boolean charge = reference.startsWith("tu_");
        var transfer = new Transfer(Ids.next(charge ? "ch_" : "po_"), reference, amount);
        transfer.status = status;
        (charge ? charges : payouts).add(transfer);
        byKey.put(reference, transfer);
        return transfer;
    }

    public synchronized void clear() {
        charges.clear();
        payouts.clear();
        byKey.clear();
    }

    /** How many there are for a reference: more than one means money was taken or paid twice. */
    public synchronized long count(String reference) {
        return (reference.startsWith("tu_") ? charges : payouts).stream().filter(t -> t.reference.equals(reference)).count();
    }

    @Override
    protected Answer handle(HttpExchange exchange, JsonNode body) throws Exception {
        if (!"test-token-funding-to-network".equals(exchange.getRequestHeaders().getFirst("X-Caller-Token"))) {
            return Answer.problem(401, "caller-unknown");
        }
        var what = exchange.getRequestURI().getPath().substring("/v1/".length());
        if (what.equals("payment-methods")) {
            var token = body.required("token").asString();
            return react("link", token, () -> new Answer(201, map("id", "npm_" + token.replace('-', '_'),
                    "kind", token.equals("test-bank") ? "bank" : "card", "brand", token.equals("test-bank") ? "Test Bank" : "Visa",
                    "last4", last4 != null ? last4 : token.equals("test-bank") ? "6789" : "4242")));
        }
        var list = what.equals("charges") ? charges : payouts;
        if (exchange.getRequestMethod().equals("POST")) {
            var key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
            return react(what.equals("charges") ? "charge" : "payout", body.required("paymentMethod").asString(),
                    () -> create(list, key, body));
        }
        var query = query(exchange.getRequestURI().getRawQuery());
        var reference = query.get("reference");
        if (reference != null) {
            return react("find", reference, () -> new Answer(200, map("items", list.stream()
                    .filter(t -> t.reference.equals(reference)).map(Transfer::json).toList(), "next", null)));
        }
        return react("all", what, () -> {
            int from = query.containsKey("after") ? Integer.parseInt(query.get("after")) : 0;
            int to = Math.min(list.size(), from + Integer.parseInt(query.get("limit")));
            return new Answer(200, map("items", list.subList(from, to).stream().map(Transfer::json).toList(),
                    "next", to < list.size() ? "" + to : null));
        });
    }

    private Answer create(List<Transfer> list, String key, JsonNode body) {
        var before = byKey.get(key);
        if (before != null) {
            return new Answer(200, before.json());
        }
        var transfer = new Transfer(Ids.next(list == charges ? "ch_" : "po_"), body.required("reference").asString(),
                body.required("amount").asLong());
        list.add(transfer);
        byKey.put(key, transfer);
        return new Answer(201, transfer.json());
    }

    private static Map<String, String> query(String raw) {
        var query = new HashMap<String, String>();
        for (var pair : raw == null ? new String[0] : raw.split("&")) {
            var parts = pair.split("=", 2);
            query.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
        }
        return query;
    }
}
