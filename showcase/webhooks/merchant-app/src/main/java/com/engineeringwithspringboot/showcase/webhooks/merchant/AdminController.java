package com.engineeringwithspringboot.showcase.webhooks.merchant;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * The demo merchant's admin API: what its hooks received and booked, and the fault controls. The platform's UI
 * reaches it through the gateway's demo route ({@code /api/demo-merchant/**}), which exists only in local runs.
 */
@RestController
@RequestMapping("/admin")
class AdminController {

    static final String ACCOUNT = "acct_[a-z0-9_]{1,40}";

    record Info(String hookBaseUrl, List<String> hooks) {
    }

    record Behaviour(@NotNull @Size(max = 10) List<@Valid Rule> rules, boolean refuseChallenge) {
    }

    record Secret(@NotNull String secret) {
    }

    record Secrets(@NotNull @Size(max = 5) List<String> secrets) {
    }

    record MirroredOrder(UUID orderId, String status, int version, Instant updatedAt) {
    }

    record Booking(UUID orderId, long amountCents, String webhookId, Instant bookedAt) {
    }

    record Revenue(List<Booking> entries, long count, long totalCents) {
    }

    private final Hooks hooks;
    private final Received received;
    private final JdbcClient jdbc;
    private final MerchantProperties properties;

    AdminController(Hooks hooks, Received received, JdbcClient jdbc, MerchantProperties properties) {
        this.hooks = hooks;
        this.received = received;
        this.jdbc = jdbc;
        this.properties = properties;
    }

    @Operation(summary = "Where the platform reaches this server's hooks, and the hooks configured so far")
    @GetMapping("/info")
    Info info() {
        return new Info(properties.publicBaseUrl().replaceAll("/+$", "") + "/hooks", hooks.names());
    }

    @GetMapping("/hooks/{name}")
    Hooks.View hook(@PathVariable @Pattern(regexp = Hooks.NAME) String name) {
        return hooks.view(name);
    }

    @Operation(summary = "Set the fault rules and whether the challenge is refused",
            description = "Lets go of held requests and closes the hold gate again.")
    @PutMapping("/hooks/{name}/behaviour")
    Hooks.View behave(@PathVariable @Pattern(regexp = Hooks.NAME) String name, @Valid @RequestBody Behaviour body) {
        for (var rule : body.rules()) {
            if (rule.action().equals("fail") && rule.status() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "a fail rule needs a status");
            }
        }
        hooks.behave(name, body.rules(), body.refuseChallenge());
        return hooks.view(name);
    }

    @Operation(summary = "Add a secret to verify with (newest first)")
    @PostMapping("/hooks/{name}/secrets")
    Hooks.View addSecret(@PathVariable @Pattern(regexp = Hooks.NAME) String name, @Valid @RequestBody Secret body) {
        hooks.addSecret(name, body.secret());
        return hooks.view(name);
    }

    @Operation(summary = "Verify with exactly these secrets")
    @PutMapping("/hooks/{name}/secrets")
    Hooks.View replaceSecrets(@PathVariable @Pattern(regexp = Hooks.NAME) String name,
                              @Valid @RequestBody Secrets body) {
        hooks.replaceSecrets(name, body.secrets());
        return hooks.view(name);
    }

    @DeleteMapping("/hooks/{name}/secrets/{fingerprint}")
    Hooks.View removeSecret(@PathVariable @Pattern(regexp = Hooks.NAME) String name,
                            @PathVariable @Pattern(regexp = "[0-9a-f]{12}") String fingerprint) {
        hooks.removeSecret(name, fingerprint);
        return hooks.view(name);
    }

    @Operation(summary = "Let held requests go on (and later ones pass) until the behaviour changes")
    @PostMapping("/hooks/{name}/release")
    Hooks.View release(@PathVariable @Pattern(regexp = Hooks.NAME) String name) {
        hooks.release(name);
        return hooks.view(name);
    }

    @Operation(summary = "What the hook received, newest first, with its verdict")
    @GetMapping("/hooks/{name}/requests")
    List<Received.Request> requests(@PathVariable @Pattern(regexp = Hooks.NAME) String name,
                                    @RequestParam(defaultValue = "100") @Min(1) @Max(500) int limit) {
        return received.list(name, limit);
    }

    @DeleteMapping("/hooks/{name}/requests")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void clearRequests(@PathVariable @Pattern(regexp = Hooks.NAME) String name) {
        received.clear(name);
    }

    @Operation(summary = "The merchant's copy of its orders, built from webhooks")
    @GetMapping("/accounts/{accountId}/orders")
    List<MirroredOrder> orders(@PathVariable @Pattern(regexp = ACCOUNT) String accountId) {
        return jdbc.sql("""
                SELECT order_id, status, version, updated_at FROM orders_mirror WHERE account_id = :account
                ORDER BY updated_at DESC LIMIT 200""")
                .param("account", accountId).query(MirroredOrder.class).list();
    }

    @GetMapping("/accounts/{accountId}/orders/{orderId}")
    MirroredOrder order(@PathVariable @Pattern(regexp = ACCOUNT) String accountId, @PathVariable UUID orderId) {
        return jdbc.sql("""
                SELECT order_id, status, version, updated_at FROM orders_mirror
                WHERE account_id = :account AND order_id = :order""")
                .param("account", accountId).param("order", orderId).query(MirroredOrder.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no such order here"));
    }

    @Operation(summary = "Revenue booked from order.paid webhooks")
    @GetMapping("/accounts/{accountId}/revenue")
    Revenue revenue(@PathVariable @Pattern(regexp = ACCOUNT) String accountId) {
        var entries = jdbc.sql("""
                SELECT order_id, amount_cents, webhook_id, booked_at FROM ledger WHERE account_id = :account
                ORDER BY id DESC LIMIT 200""")
                .param("account", accountId).query(Booking.class).list();
        var totals = jdbc.sql("SELECT count(*), coalesce(sum(amount_cents), 0) FROM ledger WHERE account_id = :account")
                .param("account", accountId).query((rs, n) -> new long[] {rs.getLong(1), rs.getLong(2)}).single();
        return new Revenue(entries, totals[0], totals[1]);
    }
}
