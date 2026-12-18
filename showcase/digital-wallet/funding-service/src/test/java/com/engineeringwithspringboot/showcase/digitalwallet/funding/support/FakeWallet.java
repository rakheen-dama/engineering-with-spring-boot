package com.engineeringwithspringboot.showcase.digitalwallet.funding.support;

import com.sun.net.httpserver.HttpExchange;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import tools.jackson.databind.JsonNode;

/**
 * wallet-service's /internal as contracts/openapi/postings-api.yaml has it, with its walls: each step once, and in order.
 * Operations: {@code account}, then each kind of posting by its account, {@code totals}.
 */
public final class FakeWallet extends Stub {

    public record Movement(String kind, String accountId, long amount, String reference, String key) {
    }

    /** Where somebody's money is. */
    public record Place(long balance, long onHold, long paidOut) {
    }

    private final Map<String, String> accounts = new ConcurrentHashMap<>();          // user -> account
    private final Map<String, Long> balances = new ConcurrentHashMap<>();
    private final Map<String, Movement> byKey = new ConcurrentHashMap<>();
    public final List<Movement> movements = new CopyOnWriteArrayList<>();
    public volatile Map<String, Long> totals = Map.of("toppedUp", 0L, "onHold", 0L, "paidOut", 0L);

    public String open(String userId, long balance) {
        var account = Ids.next("acc_");
        accounts.put(userId, account);
        balances.put(account, balance);
        return account;
    }

    public void forget(String userId) {
        accounts.remove(userId);
    }

    /** Somebody pays them. */
    public void receive(String accountId, long amount) {
        balances.merge(accountId, amount, Long::sum);
    }

    public Place place(String accountId) {
        return new Place(balances.get(accountId), sum(accountId, "cash_out_hold") - sum(accountId, "cash_out_paid")
                - sum(accountId, "cash_out_given_back"), sum(accountId, "cash_out_paid") - sum(accountId, "cash_out_returned"));
    }

    public List<String> kinds(String reference) {
        return movements.stream().filter(m -> m.reference().equals(reference)).map(Movement::kind).toList();
    }

    private long sum(String accountId, String kind) {
        return movements.stream().filter(m -> m.accountId().equals(accountId) && m.kind().equals(kind))
                .mapToLong(Movement::amount).sum();
    }

    @Override
    protected Answer handle(HttpExchange exchange, JsonNode body) throws Exception {
        if (!"test-token-funding-to-wallet".equals(exchange.getRequestHeaders().getFirst("X-Caller-Token"))) {
            return Answer.problem(401, "caller-unknown");
        }
        var path = exchange.getRequestURI().getPath();
        if (path.startsWith("/internal/accounts/")) {
            var user = path.substring("/internal/accounts/".length());
            return react("account", user, () -> accounts.containsKey(user)
                    ? new Answer(200, Map.of("accountId", accounts.get(user), "newField", 1)) : Answer.problem(404, "not-found"));
        }
        if (path.equals("/internal/totals")) {
            return react("totals", "", () -> new Answer(200, totals));
        }
        if (exchange.getRequestMethod().equals("GET")) {
            var reference = exchange.getRequestURI().getQuery().substring("reference=".length());
            return react("recorded", reference, () -> new Answer(200, Map.of("items", movements.stream()
                    .filter(m -> m.reference().equals(reference)).map(m -> Map.of("kind", m.kind(), "accountId", m.accountId(),
                            "amount", m.amount(), "movementId", "mv_" + m.key(), "newField", 1)).toList())));
        }
        var movement = new Movement(body.required("kind").asString(), body.required("accountId").asString(),
                body.required("amount").asLong(), body.required("reference").asString(),
                exchange.getRequestHeaders().getFirst("Idempotency-Key"));
        return react(movement.kind(), movement.accountId(), () -> post(movement));
    }

    /** Booked by somebody else, under a key that isn't funding-service's. */
    public void book(String kind, String accountId, long amount, String reference) {
        post(new Movement(kind, accountId, amount, reference, "by-hand:" + kind + reference));
    }

    private Answer post(Movement m) {
        var before = byKey.get(m.key());
        if (before != null) {
            return before.equals(m) ? posted(m, true) : Answer.problem(422, "idempotency-key-reused");
        }
        var done = kinds(m.reference());
        long effect = switch (m.kind()) {
            case "top_up", "cash_out_given_back", "cash_out_returned" -> m.amount();
            case "cash_out_hold" -> -m.amount();
            default -> 0;
        };
        boolean outcome = m.kind().equals("cash_out_paid") || m.kind().equals("cash_out_given_back");
        if (done.contains(m.kind()) || outcome && (done.contains("cash_out_paid") || done.contains("cash_out_given_back"))) {
            return Answer.problem(409, "movement-recorded");
        }
        if (outcome && !done.contains("cash_out_hold")) {
            return Answer.problem(409, "cash-out-not-held");
        }
        if (m.kind().equals("cash_out_returned") && !done.contains("cash_out_paid")) {
            return Answer.problem(409, "cash-out-not-paid");
        }
        var balance = balances.get(m.accountId());
        if (balance == null) {
            return Answer.problem(404, "not-found");
        }
        if (balance + effect < 0) {
            return new Answer(422, map("status", 422, "code", "insufficient-funds", "balance", balance));
        }
        balances.put(m.accountId(), balance + effect);
        byKey.put(m.key(), m);
        movements.add(m);
        return posted(m, false);
    }

    private static Answer posted(Movement m, boolean replayed) {
        return new Answer(replayed ? 200 : 201, map("movementId", "mv_" + m.key(), "occurredAt", Instant.now().toString(),
                "replayed", replayed, "facts", List.of()));
    }
}
