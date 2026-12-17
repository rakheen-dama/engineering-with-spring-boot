package com.engineeringwithspringboot.showcase.webhooks.orders;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The merchant's orders, reached through the gateway at {@code /api/accounts/{accountId}/orders}. */
@RestController
@RequestMapping("/accounts/{accountId}/orders")
class OrdersController {

    static final String ACCOUNT = "acct_[a-z0-9_]{1,40}";

    /** @param amountCents in cents; 0 is a valid amount, a missing one is not */
    record NewOrder(@NotNull @Min(0) @Max(100_000_000_00L) Long amountCents) {
    }

    private final Orders orders;

    OrdersController(Orders orders) {
        this.orders = orders;
    }

    @Operation(summary = "Create an order (emits order.created)")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Order create(@PathVariable @Pattern(regexp = ACCOUNT) String accountId, @Valid @RequestBody NewOrder body) {
        return orders.create(accountId, body.amountCents());
    }

    @Operation(summary = "Pay a created order (emits order.paid)")
    @PostMapping("/{id}/pay")
    Order pay(@PathVariable @Pattern(regexp = ACCOUNT) String accountId, @PathVariable UUID id) {
        return orders.pay(accountId, id);
    }

    @Operation(summary = "Ship a paid order (emits order.shipped)")
    @PostMapping("/{id}/ship")
    Order ship(@PathVariable @Pattern(regexp = ACCOUNT) String accountId, @PathVariable UUID id) {
        return orders.ship(accountId, id);
    }

    @GetMapping("/{id}")
    Order get(@PathVariable @Pattern(regexp = ACCOUNT) String accountId, @PathVariable UUID id) {
        return orders.find(accountId, id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no such order"));
    }

    @Operation(summary = "The account's orders, newest first")
    @GetMapping
    List<Order> list(@PathVariable @Pattern(regexp = ACCOUNT) String accountId,
                     @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return orders.list(accountId, limit);
    }
}
