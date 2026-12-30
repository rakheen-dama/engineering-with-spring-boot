package com.engineeringwithspringboot.jobscheduler.outside;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * What arrived, and what came of it. An idempotency key it has seen has no second effect, which is what Stripe and most
 * payment systems do. A task can be told to fail or to take its time.
 */
@Component
public class World {

    /** {@code late}: how long after its due time the call came. {@code effect}: false if the key was known, or it failed. */
    public record Call(String task, String userId, String parameters, String key, Instant due, Instant at,
                       boolean effect) {

        public Duration late() {
            return Duration.between(due, at);
        }
    }

    /** {@code status} 200 or an error; {@code takes}: how long until it answers. */
    public record Rule(int status, Duration takes) {

        static final Rule FINE = new Rule(200, Duration.ZERO);
    }

    public record Stats(int calls, int effects, int withinTwoSeconds, long p50LateMillis, long p99LateMillis,
                        long mostLateMillis) {
    }

    private static final int REMEMBERED = 200_000;

    private final Map<String, Rule> rules = new ConcurrentHashMap<>();
    private final Deque<Call> calls = new ArrayDeque<>();
    private final Map<String, Boolean> keys = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            return size() > REMEMBERED;
        }
    };

    public void rule(String task, Rule rule) {
        rules.put(task, rule);
    }

    Rule rule(String task) {
        return rules.getOrDefault(task, Rule.FINE);
    }

    /** Records the call when it arrives. */
    synchronized void arrived(String task, String userId, String parameters, String key, Instant due) {
        boolean effect = rule(task).status() == 200 && (key == null || keys.put(key, true) == null);
        calls.add(new Call(task, userId, parameters, key, due, Instant.now(), effect));
        if (calls.size() > REMEMBERED) {
            calls.remove();
        }
    }

    public synchronized List<Call> calls() {
        return List.copyOf(calls);
    }

    public synchronized void forget() {
        calls.clear();
    }

    Stats stats() {
        var all = calls();
        var late = new ArrayList<>(all.stream().map(call -> call.late().toMillis()).toList());
        Collections.sort(late);
        return new Stats(all.size(), (int) all.stream().filter(Call::effect).count(),
                (int) late.stream().filter(l -> l <= 2_000).count(), at(late, 0.5), at(late, 0.99), at(late, 1));
    }

    private static long at(List<Long> sorted, double share) {
        return sorted.isEmpty() ? 0 : sorted.get(Math.max(0, (int) Math.ceil(share * sorted.size()) - 1));
    }
}
