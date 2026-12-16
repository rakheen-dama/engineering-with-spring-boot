package com.engineeringwithspringboot.digitalwallet.funding.cashout;

import com.engineeringwithspringboot.digitalwallet.funding.clients.WalletClient;
import com.engineeringwithspringboot.digitalwallet.funding.clients.WalletClient.Kind;
import com.engineeringwithspringboot.digitalwallet.funding.clients.WalletRefused;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The cash-out saga's steps, each a wallet posting with its own key (so each happens once however often it is
 * retried): hold the money ({@code payout-hold:<id>}), then settle it when the network paid
 * ({@code payout-settle:<id>}) or give it back when it failed ({@code payout-reverse:<id>}, the compensating step).
 * The wallet refuses to settle a reversed payout or reverse a settled one; the payout is then a DISCREPANCY: the
 * books and the bank disagree, and a person has to look.
 */
@Component
public class Payouts {

    private static final Logger log = LoggerFactory.getLogger(Payouts.class);

    /** The statuses in which the wallet holds the payout's money (or, payout-first, should). */
    private static final Set<String> OPEN = Set.of("HELD", "SENT", "UNKNOWN");
    /** Not yet sent to the network (a crash, or a request still running): resumed by a retry or the reconciler. */
    public static final Set<String> UNSENT = Set.of("REQUESTED", "HELD");

    private final JdbcClient db;
    private final WalletClient wallet;

    Payouts(JdbcClient db, WalletClient wallet) {
        this.db = db;
        this.wallet = wallet;
    }

    /** Holds the money in the wallet; false if the user hasn't got it (the payout is REJECTED). */
    public boolean hold(Payout p) {
        try {
            wallet.post(Kind.PAYOUT_HOLD, p.accountId(), p.amount(), p.id().toString(), "payout-hold:" + p.id());
            return true;
        } catch (WalletRefused e) {
            if (!e.type().equals("insufficient_funds")) {
                throw e;
            }
            move(p.id(), Set.of("REQUESTED"), "REJECTED");
            return false;
        }
    }

    /** The network paid: move the held money to {@code sys:paid-out}. */
    public void settle(Payout p) {
        finish(p, Kind.PAYOUT_SETTLE, "payout-settle:", "PAID");
    }

    /** The network failed it: give the held money back to the user. */
    public void reverse(Payout p) {
        finish(p, Kind.PAYOUT_REVERSE, "payout-reverse:", "FAILED");
    }

    private void finish(Payout p, Kind kind, String keyPrefix, String status) {
        var current = find(p.id()).orElseThrow();
        if (current.status().equals(status)) {
            return;
        }
        if (!OPEN.contains(current.status())) {
            log.warn("payout {} is {} and the network says {}: discrepancy", p.id(), current.status(), status);
            status(p.id(), "DISCREPANCY");
            return;
        }
        try {
            wallet.post(kind, p.accountId(), p.amount(), p.id().toString(), keyPrefix + p.id());
            move(p.id(), OPEN, status);
        } catch (WalletRefused e) {
            log.warn("wallet refused to {} payout {}: {}", kind, p.id(), e.getMessage());
            status(p.id(), "DISCREPANCY");
        }
    }

    public void status(UUID id, String status) {
        db.sql("UPDATE payouts SET status = :status, updated_at = now() WHERE id = :id")
                .param("status", status).param("id", id).update();
    }

    /**
     * Moves a payout to {@code status} only from one of {@code from}, in one statement: the flow's own writes (HELD,
     * SENT, UNKNOWN) must never overwrite PAID or FAILED from a webhook that arrived while the network call ran.
     */
    public boolean move(UUID id, Set<String> from, String status) {
        return db.sql("UPDATE payouts SET status = :status, updated_at = now() WHERE id = :id AND status IN (:from)")
                .param("status", status).param("id", id).param("from", from).update() == 1;
    }

    /** The network has the payout: SENT, unless a webhook has already finished it. */
    public void sent(UUID id, String networkPayoutId) {
        db.sql("UPDATE payouts SET network_payout_id = :network, updated_at = now() WHERE id = :id")
                .param("network", networkPayoutId).param("id", id).update();
        move(id, Set.of("REQUESTED", "HELD", "UNKNOWN"), "SENT");
    }

    public Optional<Payout> find(UUID id) {
        return db.sql("SELECT * FROM payouts WHERE id = :id").param("id", id).query(Payout.class).optional();
    }

    /**
     * Payouts with no outcome yet, untouched for {@code olderThan}: least recently looked at first, and each one
     * returned is marked as looked at, so payouts that can't be settled yet don't keep later ones from their turn.
     */
    public List<Payout> open(java.time.Duration olderThan) {
        return db.sql("""
                UPDATE payouts SET updated_at = now()
                WHERE id IN (SELECT id FROM payouts WHERE status IN ('REQUESTED', 'HELD', 'SENT', 'UNKNOWN')
                             AND updated_at < now() - make_interval(secs => :seconds)
                             ORDER BY updated_at LIMIT 100)
                RETURNING *""")
                .param("seconds", olderThan.toMillis() / 1000.0).query(Payout.class).list();
    }

    Optional<Payout> byKey(String key) {
        return db.sql("SELECT * FROM payouts WHERE idempotency_key = :key").param("key", key).query(Payout.class).optional();
    }

    boolean insert(UUID id, String accountId, long amount, String bankAccount, String key, String hash) {
        return db.sql("""
                INSERT INTO payouts (id, account_id, amount, bank_account, idempotency_key, request_hash, status)
                VALUES (:id, :account, :amount, :bank, :key, :hash, 'REQUESTED')
                ON CONFLICT (idempotency_key) DO NOTHING""")
                .param("id", id).param("account", accountId).param("amount", amount).param("bank", bankAccount)
                .param("key", key).param("hash", hash).update() == 1;
    }
}
