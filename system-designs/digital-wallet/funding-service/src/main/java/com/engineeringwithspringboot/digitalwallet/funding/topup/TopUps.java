package com.engineeringwithspringboot.digitalwallet.funding.topup;

import com.engineeringwithspringboot.digitalwallet.funding.FundingHooks.Point;
import com.engineeringwithspringboot.digitalwallet.funding.FundingProperties;
import com.engineeringwithspringboot.digitalwallet.funding.FundingProperties.Credit;
import com.engineeringwithspringboot.digitalwallet.funding.FundingProperties.NetworkKey;
import com.engineeringwithspringboot.digitalwallet.funding.Hooks;
import com.engineeringwithspringboot.digitalwallet.funding.clients.NetworkClient;
import com.engineeringwithspringboot.digitalwallet.funding.clients.WalletClient;
import com.engineeringwithspringboot.digitalwallet.funding.web.ApiException;
import com.engineeringwithspringboot.digitalwallet.funding.web.Hashes;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

/**
 * Top-ups: record the request, charge the card, and credit the wallet once the charge is confirmed.
 * <ul>
 *   <li>Episode 7, when to credit: {@code on-accept} ❌ credits as soon as the network accepts the charge; a charge
 *       declined afterwards leaves money in the wallet that never arrived. {@code on-webhook} credits on
 *       {@code charge.succeeded} only.
 *   <li>Episode 7b, which key the network sees: a retry after a lost reply, or after a crash between the network's
 *       answer and recording it (the client retries with its key, and the top-up is resumed), charges again with
 *       {@code per-attempt} ❌ keys and is answered with the first charge with {@code per-top-up}.
 * </ul>
 * The wallet credit's own key is {@code top-up:<id>}: however many times it is posted, the wallet credits once.
 */
@Component
public class TopUps {

    private static final Logger log = LoggerFactory.getLogger(TopUps.class);

    public record Request(String accountId, long amount, String card) {
    }

    private final JdbcClient db;
    private final NetworkClient network;
    private final WalletClient wallet;
    private final FundingProperties properties;
    private final Hooks hooks;

    TopUps(JdbcClient db, NetworkClient network, WalletClient wallet, FundingProperties properties, Hooks hooks) {
        this.db = db;
        this.network = network;
        this.wallet = wallet;
        this.properties = properties;
        this.hooks = hooks;
    }

    public TopUp start(String idempotencyKey, Request r) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_request", "Idempotency-Key is required");
        }
        if (r.amount() <= 0 || r.accountId() == null || r.card() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_request", "accountId, amount > 0 and card are required");
        }
        var hash = Hashes.sha256(r.accountId() + "|" + r.amount() + "|" + r.card());
        var id = UUID.randomUUID();
        var inserted = db.sql("""
                INSERT INTO top_ups (id, account_id, amount, card, idempotency_key, request_hash, status)
                VALUES (:id, :account, :amount, :card, :key, :hash, 'PENDING')
                ON CONFLICT (idempotency_key) DO NOTHING""")
                .param("id", id).param("account", r.accountId()).param("amount", r.amount()).param("card", r.card())
                .param("key", idempotencyKey).param("hash", hash).update() == 1;
        var topUp = inserted ? find(id).orElseThrow() : byKey(idempotencyKey);
        if (!topUp.requestHash().equals(hash)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "idempotency_key_reused",
                    "key " + idempotencyKey + " was used for a different top-up");
        }
        if (topUp.chargeId() != null || !topUp.status().equals("PENDING")) {
            return topUp;           // a retry of a top-up that got as far as the network's answer
        }
        return charge(topUp);       // new, or resumed after a crash before the network's answer was recorded
    }

    private TopUp charge(TopUp topUp) {
        NetworkClient.Charge charge;
        try {
            charge = network.charge(() -> networkKey(topUp), topUp.amount(), topUp.card(), topUp.id().toString());
        } catch (RestClientException e) {
            log.warn("no answer from the network for top-up {}; the reconciler looks it up later", topUp.id(), e);
            return topUp;
        }
        hooks.at(Point.AFTER_CHARGE_CALL, topUp.id());
        db.sql("""
                UPDATE top_ups SET charge_id = :charge, attempts = attempts + 1, updated_at = now()
                WHERE id = :id AND charge_id IS NULL""").param("charge", charge.id()).param("id", topUp.id()).update();
        if (properties.credit() == Credit.ON_ACCEPT) {
            credit(topUp);
        }
        return find(topUp.id()).orElseThrow();
    }

    /** The key the network sees for this top-up's charge (episode 7b). */
    private String networkKey(TopUp topUp) {
        return properties.networkKey() == NetworkKey.PER_TOP_UP ? topUp.id().toString() : UUID.randomUUID().toString();
    }

    /** Credits the wallet (key {@code top-up:<id>}: once, however often this runs) and marks the top-up CREDITED. */
    public void credit(TopUp topUp) {
        credit(topUp, "top-up:" + topUp.id());
    }

    public void credit(TopUp topUp, String walletKey) {
        wallet.post(WalletClient.Kind.TOP_UP, topUp.accountId(), topUp.amount(), topUp.id().toString(), walletKey);
        db.sql("UPDATE top_ups SET status = 'CREDITED', updated_at = now() WHERE id = :id AND status = 'PENDING'")
                .param("id", topUp.id()).update();
    }

    public void fail(TopUp topUp) {
        db.sql("UPDATE top_ups SET status = 'FAILED', updated_at = now() WHERE id = :id AND status = 'PENDING'")
                .param("id", topUp.id()).update();
    }

    public void adoptCharge(TopUp topUp, String chargeId) {
        db.sql("UPDATE top_ups SET charge_id = :charge, updated_at = now() WHERE id = :id AND charge_id IS NULL")
                .param("charge", chargeId).param("id", topUp.id()).update();
    }

    public Optional<TopUp> find(UUID id) {
        return db.sql("SELECT * FROM top_ups WHERE id = :id").param("id", id).query(TopUp.class).optional();
    }

    public Optional<TopUp> byCharge(String chargeId) {
        return db.sql("SELECT * FROM top_ups WHERE charge_id = :charge").param("charge", chargeId).query(TopUp.class).optional();
    }

    private TopUp byKey(String key) {
        return db.sql("SELECT * FROM top_ups WHERE idempotency_key = :key").param("key", key).query(TopUp.class).single();
    }
}
