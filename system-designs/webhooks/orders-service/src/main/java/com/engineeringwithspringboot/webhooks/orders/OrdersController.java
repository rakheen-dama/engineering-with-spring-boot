package com.engineeringwithspringboot.webhooks.orders;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The merchant's orders API, reached through the gateway. Spec: {@code contracts/openapi/orders-service.yaml}. */
@RestController
@RequestMapping("/accounts/{accountId}/orders")
class OrdersController {

    /** {@code amountCents} is required (0 is a valid amount, a missing one is not). */
    record NewOrder(Long amountCents) {
    }

    private final Orders orders;

    OrdersController(Orders orders) {
        this.orders = orders;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Order create(@PathVariable String accountId, @RequestBody NewOrder body) {
        if (body.amountCents() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "amountCents is required");
        }
        return orders.create(accountId, body.amountCents());
    }

    @PostMapping("/{id}/pay")
    Order pay(@PathVariable String accountId, @PathVariable UUID id) {
        return orders.pay(accountId, id);
    }

    @PostMapping("/{id}/ship")
    Order ship(@PathVariable String accountId, @PathVariable UUID id) {
        return orders.ship(accountId, id);
    }

    @GetMapping("/{id}")
    Order get(@PathVariable String accountId, @PathVariable UUID id) {
        return orders.find(accountId, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @GetMapping
    List<Order> list(@PathVariable String accountId) {
        return orders.list(accountId);
    }
}
