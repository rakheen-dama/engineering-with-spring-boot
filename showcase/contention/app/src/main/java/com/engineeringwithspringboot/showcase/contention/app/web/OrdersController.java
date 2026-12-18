package com.engineeringwithspringboot.showcase.contention.app.web;

import com.engineeringwithspringboot.showcase.contention.app.orders.Order;
import com.engineeringwithspringboot.showcase.contention.app.orders.Orders;
import com.engineeringwithspringboot.showcase.contention.app.support.Buyers;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Checkouts and paid orders. Every call says who is asking; somebody else's order answers 403 not-yours. */
@RestController
@RequestMapping("/api/orders")
class OrdersController {

    record Asking(@NotNull @Pattern(regexp = Buyers.PATTERN, message = Buyers.MESSAGE) String buyer) {
    }

    private final Orders orders;

    OrdersController(Orders orders) {
        this.orders = orders;
    }

    @Operation(summary = "A buyer's orders, newest first",
            description = "status=paid leaves out the others; before=<the last order's id> gives the next page")
    @GetMapping
    List<Order> list(@RequestParam @Pattern(regexp = Buyers.PATTERN, message = Buyers.MESSAGE) String buyer,
                     @RequestParam(required = false) @Pattern(regexp = "paid", message = "must be paid, or left out") String status,
                     @RequestParam(required = false) UUID before,
                     @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return orders.of(buyer, status != null, before, limit);
    }

    @GetMapping("/{id}")
    Order get(@PathVariable UUID id,
              @RequestParam @Pattern(regexp = Buyers.PATTERN, message = Buyers.MESSAGE) String buyer) {
        return orders.get(id, buyer);
    }

    @Operation(summary = "Pay for what is held, and get the tickets", description = """
            Safe to repeat: a paid order answers with the same tickets. 409 hold-expired when the deadline has passed.
            The payment is a demo step, no card is charged.""")
    @PostMapping("/{id}/pay")
    Orders.Result pay(@PathVariable UUID id, @Valid @RequestBody Asking body) {
        return orders.pay(id, body.buyer());
    }

    @Operation(summary = "Give the hold up; everything is back on sale at once")
    @PostMapping("/{id}/release")
    Orders.Result release(@PathVariable UUID id, @Valid @RequestBody Asking body) {
        return orders.release(id, body.buyer());
    }
}
