package com.engineeringwithspringboot.digitalwallet.network;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * The processor's books, in memory. A charge or payout is created "processing" and settles after
 * {@code settle-delay}: a charge succeeds unless the card is the decline test card (or the decline fault is on), a
 * payout is paid unless the payout fault is on. Each settlement is reported by an event ({@link Webhooks}).
 */
@Component
public class Network implements DisposableBean {

    public record Charge(String id, long amount, String card, String reference, String status, Instant created) {
    }

    public record Payout(String id, long amount, String bankAccount, String reference, String status, Instant created) {
    }

    /** The first answer to an idempotency key, and the request it answered (a different request is refused). */
    record Stored(String requestFingerprint, Object response) {
    }

    public static final String DECLINED_CARD = "4000000000000002";

    final Faults faults;
    private final Map<String, Charge> charges = new ConcurrentHashMap<>();
    private final Map<String, Payout> payouts = new ConcurrentHashMap<>();
    private final Map<String, Stored> keys = new ConcurrentHashMap<>();
    private final AtomicLong ids = new AtomicLong();
    private final ScheduledExecutorService settler = Executors.newScheduledThreadPool(1, Thread.ofVirtual().factory());
    private final NetworkProperties properties;
    private final Webhooks webhooks;

    Network(NetworkProperties properties, Webhooks webhooks, Faults faults) {
        this.properties = properties;
        this.faults = faults;
        this.webhooks = webhooks;
    }

    /** Creates a charge, or returns the one this key already created. */
    public synchronized Object charge(String key, long amount, String card, String reference) {
        var fingerprint = "charge|" + amount + "|" + card + "|" + reference;
        var stored = keys.get("charge:" + key);
        if (stored != null) {
            return replay(stored, fingerprint);
        }
        var charge = new Charge("ch_" + ids.incrementAndGet(), amount, card, reference, "processing", Instant.now());
        charges.put(charge.id(), charge);
        keys.put("charge:" + key, new Stored(fingerprint, charge));
        var decline = DECLINED_CARD.equals(card) || Faults.take(faults.declineAfterAccept);
        settler.schedule(() -> settleCharge(charge.id(), decline ? "failed" : "succeeded"),
                properties.settleDelay().toMillis(), TimeUnit.MILLISECONDS);
        return charge;
    }

    public synchronized Object payout(String key, long amount, String bankAccount, String reference) {
        var fingerprint = "payout|" + amount + "|" + bankAccount + "|" + reference;
        var stored = keys.get("payout:" + key);
        if (stored != null) {
            return replay(stored, fingerprint);
        }
        var payout = new Payout("po_" + ids.incrementAndGet(), amount, bankAccount, reference, "processing", Instant.now());
        payouts.put(payout.id(), payout);
        keys.put("payout:" + key, new Stored(fingerprint, payout));
        var fail = Faults.take(faults.failPayouts);
        settler.schedule(() -> settlePayout(payout.id(), fail ? "failed" : "paid"),
                properties.settleDelay().toMillis(), TimeUnit.MILLISECONDS);
        return payout;
    }

    public Charge charge(String id) {
        return charges.get(id);
    }

    public Payout payout(String id) {
        return payouts.get(id);
    }

    public List<Charge> chargesFor(String reference) {
        return charges.values().stream().filter(c -> Objects.equals(c.reference(), reference))
                .sorted(java.util.Comparator.comparing(Charge::id)).toList();
    }

    public List<Payout> payoutsFor(String reference) {
        return payouts.values().stream().filter(p -> Objects.equals(p.reference(), reference))
                .sorted(java.util.Comparator.comparing(Payout::id)).toList();
    }

    /** What really moved: money charged (and settled), money paid out. */
    public Map<String, Long> totals() {
        long charged = charges.values().stream().filter(c -> c.status().equals("succeeded")).mapToLong(Charge::amount).sum();
        long paidOut = payouts.values().stream().filter(p -> p.status().equals("paid")).mapToLong(Payout::amount).sum();
        long processing = charges.values().stream().filter(c -> c.status().equals("processing")).count()
                + payouts.values().stream().filter(p -> p.status().equals("processing")).count();
        return Map.of("charged", charged, "paidOut", paidOut, "processing", processing);
    }

    /** Whether the reply to the request just carried out should be lost (it is delayed past every caller's timeout). */
    public boolean loseReply() {
        return Faults.take(faults.lostReplies);
    }

    private Object replay(Stored stored, String fingerprint) {
        if (!stored.requestFingerprint().equals(fingerprint)) {
            throw new IllegalArgumentException("idempotency key reused for a different request");
        }
        // The object as it is now (Stripe returns the saved response; the id is what matters here).
        return switch (stored.response()) {
            case Charge c -> charges.get(c.id());
            case Payout p -> payouts.get(p.id());
            default -> stored.response();
        };
    }

    private void settleCharge(String id, String status) {
        var settled = charges.computeIfPresent(id, (k, c) -> new Charge(c.id(), c.amount(), c.card(), c.reference(), status, c.created()));
        webhooks.publish("charge." + status, settled);
    }

    private void settlePayout(String id, String status) {
        var settled = payouts.computeIfPresent(id, (k, p) -> new Payout(p.id(), p.amount(), p.bankAccount(), p.reference(), status, p.created()));
        webhooks.publish("payout." + status, settled);
    }

    @Override
    public void destroy() {
        settler.shutdownNow();
    }
}
