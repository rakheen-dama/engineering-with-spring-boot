package com.engineeringwithspringboot.multistep.web;

import com.engineeringwithspringboot.multistep.external.Inventory;
import com.engineeringwithspringboot.multistep.loyalty.LoyaltyAccounts;
import com.engineeringwithspringboot.multistep.order.Audit;
import com.engineeringwithspringboot.multistep.order.OrderRequest;
import com.engineeringwithspringboot.multistep.order.OrderService;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class OrderController {

    private final OrderService orders;
    private final Audit audit;
    private final Inventory inventory;
    private final LoyaltyAccounts loyalty;

    public OrderController(OrderService orders, Audit audit, Inventory inventory, LoyaltyAccounts loyalty) {
        this.orders = orders;
        this.audit = audit;
        this.inventory = inventory;
        this.loyalty = loyalty;
    }

    public record Placed(long id) {
    }

    public record Stock(int available) {
    }

    /** Some strategies finish before answering, others only start: either way the client polls GET /orders/{id}. */
    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Placed place(@RequestParam(defaultValue = "saga") String strategy, @RequestBody OrderRequest request) {
        return new Placed(orders.place(strategy, request));
    }

    @GetMapping("/orders/{id}")
    public Audit.OrderFacts get(@PathVariable long id) {
        return audit.facts(id);
    }

    /** The warehouse scanner: "picked". */
    @PostMapping("/orders/{id}/picked")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void picked(@PathVariable long id) {
        orders.picked(id);
    }

    @PutMapping("/stock/{sku}")
    public void stock(@PathVariable String sku, @RequestBody Stock stock) {
        inventory.addSku(sku, stock.available());
    }

    /** Episode 9: what the customer's loyalty workflow has credited (orders placed with ?strategy=temporal). */
    @GetMapping("/customers/{customerId}/loyalty")
    public LoyaltyAccounts.Account loyalty(@PathVariable String customerId) {
        return loyalty.get(customerId);
    }

    /** Per strategy: what customers and finance would complain about. {@code ?sku=} narrows it to one load-test run. */
    @GetMapping("/audit")
    public List<Audit.Violations> audit(@RequestParam(required = false) String sku) {
        return audit.report(sku);
    }
}
