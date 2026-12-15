package com.engineeringwithspringboot.webhooks.receiver;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Sets up hooks and shows what the customer received and booked (for the tests, and for curl in the demo). */
@RestController
class AdminController {

    record Stats(int received, int inFlight, int maxInFlight) {
    }

    record MirroredOrder(UUID orderId, String status, int version) {
    }

    private final Hooks hooks;
    private final JdbcClient jdbc;

    AdminController(Hooks hooks, JdbcClient jdbc) {
        this.hooks = hooks;
        this.jdbc = jdbc;
    }

    @PutMapping("/admin/hooks/{name}")
    void configure(@PathVariable String name, @RequestBody Hook.Settings settings) {
        hooks.configure(name, new Hook.Settings(
                settings.secrets() == null ? List.of() : settings.secrets(),
                settings.rules() == null ? List.of() : settings.rules(),
                settings.refuseChallenge()));
    }

    @PostMapping("/admin/hooks/{name}/release")
    void release(@PathVariable String name) {
        hooks.get(name).release();
    }

    @GetMapping("/admin/hooks/{name}/requests")
    List<Hook.Received> requests(@PathVariable String name) {
        return hooks.get(name).log();
    }

    @GetMapping("/admin/hooks/{name}/stats")
    Stats stats(@PathVariable String name) {
        var hook = hooks.get(name);
        return new Stats(hook.log().size(), hook.inFlight(), hook.maxInFlight());
    }

    @GetMapping("/admin/accounts/{accountId}/orders/{orderId}")
    ResponseEntity<MirroredOrder> order(@PathVariable String accountId, @PathVariable UUID orderId) {
        return ResponseEntity.of(jdbc.sql("""
                SELECT order_id, status, version FROM orders_mirror WHERE account_id = :account AND order_id = :order""")
                .param("account", accountId).param("order", orderId).query(MirroredOrder.class).optional());
    }

    @GetMapping("/admin/accounts/{accountId}/revenue")
    Map<String, Long> revenue(@PathVariable String accountId) {
        var row = jdbc.sql("SELECT count(*), coalesce(sum(amount_cents), 0) FROM ledger WHERE account_id = :account")
                .param("account", accountId).query((rs, n) -> Map.of("entries", rs.getLong(1), "cents", rs.getLong(2)))
                .single();
        return row;
    }
}
