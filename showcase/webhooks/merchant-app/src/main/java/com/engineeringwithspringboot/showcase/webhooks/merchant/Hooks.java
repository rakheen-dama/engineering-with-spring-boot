package com.engineeringwithspringboot.showcase.webhooks.merchant;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The merchant's hooks by name: the secrets each verifies with and how it behaves, kept in the database (a restart
 * keeps them). A hook nobody configured has no secrets: it rejects every webhook. Requests held by a {@code hold}
 * rule wait in memory, behind a gate that Release opens (and that stays open until the behaviour changes).
 */
@Component
public class Hooks {

    public static final String NAME = "[a-z0-9-]{1,32}";

    /** A secret as the admin API shows it: never the value, only a fingerprint and its first characters. */
    public record SecretView(String fingerprint, String preview) {
    }

    public record View(String name, List<SecretView> secrets, List<Rule> rules, boolean refuseChallenge,
                       List<Held> held, boolean released) {
    }

    /** A request waiting at a hold. */
    public record Held(String id, String type, String webhookId, Instant since) {
    }

    private record Settings(List<String> secrets, List<Rule> rules, boolean refuseChallenge) {
        static final Settings NONE = new Settings(List.of(), List.of(), false);
    }

    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() { };
    private static final TypeReference<List<Rule>> RULES = new TypeReference<>() { };

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Map<String, CountDownLatch> gates = new ConcurrentHashMap<>();
    private final Map<String, List<Held>> held = new ConcurrentHashMap<>();

    Hooks(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public List<String> names() {
        return jdbc.sql("SELECT name FROM hooks ORDER BY name").query(String.class).list();
    }

    public View view(String name) {
        var s = settings(name);
        var gate = gates.get(name);
        return new View(name, s.secrets().stream().map(Hooks::secretView).toList(), s.rules(), s.refuseChallenge(),
                List.copyOf(held.getOrDefault(name, List.of())), gate != null && gate.getCount() == 0);
    }

    List<String> secrets(String name) {
        return settings(name).secrets();
    }

    boolean refusesChallenge(String name) {
        return settings(name).refuseChallenge();
    }

    /** Sets the rules and the challenge behaviour; lets go of anything held, and closes the gate again. */
    @Transactional
    public void behave(String name, List<Rule> rules, boolean refuseChallenge) {
        // Only the fields this operation owns: a webhook using up a rule, or a secret change, at the same moment is
        // neither undone nor restored (review of #63).
        jdbc.sql("""
                INSERT INTO hooks (name, rules, refuse_challenge) VALUES (:name, :rules::jsonb, :refuse)
                ON CONFLICT (name) DO UPDATE SET rules = excluded.rules, refuse_challenge = excluded.refuse_challenge,
                    updated_at = now()""")
                .param("name", name).param("rules", json.writeValueAsString(rules)).param("refuse", refuseChallenge)
                .update();
        var previous = gates.put(name, new CountDownLatch(1));
        if (previous != null) {
            previous.countDown();
        }
    }

    @Transactional
    public void replaceSecrets(String name, List<String> secrets) {
        secrets.forEach(Hooks::checkSecret);
        lockedSecrets(name);
        saveSecrets(name, List.copyOf(secrets));
    }

    @Transactional
    public void addSecret(String name, String secret) {
        checkSecret(secret);
        var secrets = new ArrayList<>(lockedSecrets(name));
        if (!secrets.contains(secret)) {
            secrets.addFirst(secret);
        }
        saveSecrets(name, secrets);
    }

    @Transactional
    public void removeSecret(String name, String fingerprint) {
        var current = lockedSecrets(name);
        var secrets = current.stream().filter(v -> !fingerprint(v).equals(fingerprint)).toList();
        if (secrets.size() == current.size()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no secret with that fingerprint");
        }
        saveSecrets(name, secrets);
    }

    /** The hook's secrets, its row created if need be and locked until the transaction ends. */
    private List<String> lockedSecrets(String name) {
        jdbc.sql("INSERT INTO hooks (name) VALUES (:name) ON CONFLICT (name) DO NOTHING").param("name", name).update();
        return json.readValue(jdbc.sql("SELECT secrets FROM hooks WHERE name = :name FOR UPDATE").param("name", name)
                .query(String.class).single(), STRINGS);
    }

    private void saveSecrets(String name, List<String> secrets) {
        jdbc.sql("UPDATE hooks SET secrets = :secrets::jsonb, updated_at = now() WHERE name = :name")
                .param("name", name).param("secrets", json.writeValueAsString(secrets)).update();
    }

    /** The rule that applies to this webhook (and uses it up once), or empty: process it normally. */
    @Transactional
    public Optional<Rule> ruleFor(String name, String eventType) {
        var locked = jdbc.sql("SELECT rules FROM hooks WHERE name = :name FOR UPDATE").param("name", name)
                .query(String.class).optional();
        if (locked.isEmpty()) {
            return Optional.empty();
        }
        var rules = new ArrayList<>(json.readValue(locked.get(), RULES));
        for (int i = 0; i < rules.size(); i++) {
            var rule = rules.get(i);
            if (rule.matches(eventType)) {
                rules.set(i, rule.used());
                jdbc.sql("UPDATE hooks SET rules = :rules::jsonb, updated_at = now() WHERE name = :name")
                        .param("rules", json.writeValueAsString(rules)).param("name", name).update();
                return Optional.of(rule);
            }
        }
        return Optional.empty();
    }

    /** Waits at the hook's gate until Release (or the timeout), listed as held meanwhile. */
    void hold(String name, String type, String webhookId, java.time.Duration timeout) throws InterruptedException {
        var gate = gates.computeIfAbsent(name, n -> new CountDownLatch(1));
        var entry = new Held(UUID.randomUUID().toString(), type, webhookId, Instant.now());
        var list = held.computeIfAbsent(name, n -> new CopyOnWriteArrayList<>());
        list.add(entry);
        try {
            gate.await(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } finally {
            list.remove(entry);
        }
    }

    /** Opens the gate: what is held carries on, and later requests pass until the behaviour changes. */
    public void release(String name) {
        gates.computeIfAbsent(name, n -> new CountDownLatch(1)).countDown();
    }

    public void releaseAll() {
        gates.values().forEach(CountDownLatch::countDown);
    }

    private Settings settings(String name) {
        return jdbc.sql("SELECT secrets, rules, refuse_challenge FROM hooks WHERE name = :name").param("name", name)
                .query((rs, n) -> new Settings(json.readValue(rs.getString(1), STRINGS),
                        json.readValue(rs.getString(2), RULES), rs.getBoolean(3)))
                .optional().orElse(Settings.NONE);
    }

    /** A secret the verifier can use: {@code whsec_} and Base64 that decodes (review of #63: bad padding passed). */
    static void checkSecret(String secret) {
        boolean usable = secret != null && secret.matches("whsec_[A-Za-z0-9+/=]{20,100}");
        if (usable) {
            try {
                usable = Base64.getDecoder().decode(secret.substring(6)).length >= 16;
            } catch (IllegalArgumentException e) {
                usable = false;
            }
        }
        if (!usable) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "a secret looks like whsec_<base64>");
        }
    }

    static SecretView secretView(String secret) {
        return new SecretView(fingerprint(secret), secret.substring(0, Math.min(secret.length(), 10)) + "…");
    }

    /** The first 12 hex digits of the secret's SHA-256: tells secrets apart without showing them. */
    static String fingerprint(String secret) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(secret.getBytes());
            return HexFormat.of().formatHex(digest, 0, 6);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
