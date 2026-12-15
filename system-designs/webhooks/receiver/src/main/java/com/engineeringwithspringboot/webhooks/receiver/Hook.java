package com.engineeringwithspringboot.webhooks.receiver;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * One webhook URL of the customer ({@code /hooks/{name}}): the secrets it verifies with, how it behaves, and every
 * request it received. Behaviour is a list of rules, the first that matches the event type and has uses left wins:
 * {@code ok}, {@code fail} (answer {@code status}, with {@code Retry-After} if set) or {@code hold} (wait until
 * released, as a slow endpoint would; then answer {@code status} if set, or process the webhook).
 */
public final class Hook {

    /** @param type null for every type; @param times null for always */
    public record Rule(String type, String action, Integer status, Integer times, Integer retryAfter) {
    }

    /** @param refuseChallenge optional: true makes the hook fail the provider's handshake */
    public record Settings(List<String> secrets, List<Rule> rules, Boolean refuseChallenge) {
        static final Settings DEFAULT = new Settings(List.of(), List.of(), false);

        public boolean refuses() {
            return Boolean.TRUE.equals(refuseChallenge);
        }
    }

    /** A request as it arrived, and what the hook did with it. */
    public record Received(Instant at, String type, Map<String, String> headers, String body, int status, String verdict) {
    }

    private final Settings settings;
    private final List<AtomicInteger> usesLeft;
    private final CountDownLatch gate = new CountDownLatch(1);
    private final List<Received> log = new CopyOnWriteArrayList<>();
    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicInteger maxInFlight = new AtomicInteger();

    Hook(Settings settings) {
        this.settings = settings;
        this.usesLeft = settings.rules().stream()
                .map(r -> new AtomicInteger(r.times() == null ? Integer.MAX_VALUE : r.times())).toList();
    }

    public Settings settings() {
        return settings;
    }

    /** The first rule for this type with uses left (and uses one), or null: process normally. */
    Rule ruleFor(String type) {
        var rules = settings.rules();
        for (int i = 0; i < rules.size(); i++) {
            var rule = rules.get(i);
            if ((rule.type() == null || rule.type().equals(type)) && usesLeft.get(i).getAndDecrement() > 0) {
                return rule;
            }
        }
        return null;
    }

    void hold() throws InterruptedException {
        gate.await(60, TimeUnit.SECONDS);
    }

    public void release() {
        gate.countDown();
    }

    void entered() {
        maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
    }

    void left(Received received) {
        inFlight.decrementAndGet();
        log.add(received);
    }

    public List<Received> log() {
        return List.copyOf(log);
    }

    public int inFlight() {
        return inFlight.get();
    }

    public int maxInFlight() {
        return maxInFlight.get();
    }
}
