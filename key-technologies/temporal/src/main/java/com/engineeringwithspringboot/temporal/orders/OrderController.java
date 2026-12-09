package com.engineeringwithspringboot.temporal.orders;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
class OrderController {

    private final DurableOrders orders;

    OrderController(DurableOrders orders) {
        this.orders = orders;
    }

    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, String> place(@RequestBody OrderRequest order) {
        return Map.of("workflowId", orders.place(order));
    }
}
