package com.engineeringwithspringboot.multistep.order;

public record Order(
        long id,
        String strategy,
        String sku,
        int quantity,
        long amountCents,
        boolean pickRequired,
        OrderStatus status,
        Step nextStep,
        Step undoStep,
        int attempts,
        String customerId) {
}
