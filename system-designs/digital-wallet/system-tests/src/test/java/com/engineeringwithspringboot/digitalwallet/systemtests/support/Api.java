package com.engineeringwithspringboot.digitalwallet.systemtests.support;

import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** The wallet's public API, through the gateway, as a client app calls it. */
public final class Api {

    public static final String CARD = "4242424242424242";
    public static final String DECLINED_CARD = "4000000000000002";
    public static final String BANK_ACCOUNT = "000123456789";

    private final URI gateway;

    public Api(URI gateway) {
        this.gateway = gateway;
    }

    /** Opens a wallet account for a new user; returns its id. */
    public String openAccount(String userPrefix) {
        return open(userPrefix + "-" + UUID.randomUUID(), false).path("id").asString();
    }

    /** A merchant's account: many concurrent credits (episode 10). */
    public String openHotAccount(String userPrefix) {
        return open(userPrefix + "-" + UUID.randomUUID(), true).path("id").asString();
    }

    public JsonNode open(String userId, boolean hot) {
        return Http.post(gateway.resolve("/accounts"), Map.of(), Map.of("userId", userId, "hot", hot)).ok();
    }

    public Http.Response topUp(String accountId, long amount, String card, String key) {
        return Http.post(gateway.resolve("/top-ups"), Map.of("Idempotency-Key", key),
                Map.of("accountId", accountId, "amount", amount, "card", card));
    }

    public JsonNode topUpStatus(String id) {
        return Http.get(gateway.resolve("/top-ups/" + id)).ok();
    }

    /** Tops the account up and waits until the money is in it. */
    public void fund(String accountId, long amount) {
        var before = balance(accountId);
        var topUp = topUp(accountId, amount, CARD, UUID.randomUUID().toString()).ok();
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(50))
                .until(() -> topUpStatus(topUp.path("id").asString()).path("status").asString(), "CREDITED"::equals);
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(50))
                .until(() -> balance(accountId) == before + amount);
    }

    public Http.Response transfer(String from, String to, long amount) {
        return transfer(from, to, amount, UUID.randomUUID().toString());
    }

    public Http.Response transfer(String from, String to, long amount, String key) {
        var headers = new LinkedHashMap<String, String>();
        if (key != null) {
            headers.put("Idempotency-Key", key);
        }
        return Http.post(gateway.resolve("/transfers"), headers, Map.of("from", from, "to", to, "amount", amount));
    }

    public JsonNode transferStatus(String id) {
        return Http.get(gateway.resolve("/transfers/" + id)).ok();
    }

    /** What the account holds (its cached balance, sub-accounts included), from wherever the wallet reads it. */
    public long balance(String accountId) {
        return balanceView(accountId, null).path("balance").asLong();
    }

    public JsonNode balanceView(String accountId, String readAfter) {
        var headers = readAfter == null ? Map.<String, String>of() : Map.of("Wallet-Read-After", readAfter);
        return Http.get(gateway.resolve("/accounts/" + accountId + "/balance"), headers).ok();
    }

    public Http.Response cashOut(String accountId, long amount, String key) {
        return Http.post(gateway.resolve("/cash-outs"), Map.of("Idempotency-Key", key),
                Map.of("accountId", accountId, "amount", amount, "bankAccount", BANK_ACCOUNT));
    }

    public JsonNode cashOutStatus(String id) {
        return Http.get(gateway.resolve("/cash-outs/" + id)).ok();
    }

    public JsonNode notifications(String accountId) {
        return Http.get(gateway.resolve("/notifications?accountId=" + accountId)).ok();
    }
}
