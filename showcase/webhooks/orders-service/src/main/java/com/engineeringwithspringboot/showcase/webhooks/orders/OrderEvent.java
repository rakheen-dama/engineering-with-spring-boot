package com.engineeringwithspringboot.showcase.webhooks.orders;

import java.time.Instant;
import java.util.UUID;

/**
 * What happened to an order, as published on {@code orders.events} and, unchanged, delivered to webhook endpoints.
 * The shape follows Standard Webhooks' payload advice: {@code type}, {@code timestamp}, {@code data}, plus the
 * event's id (the same on every delivery attempt) and the account that owns the order.
 * Spec: {@code contracts/events/order-event.schema.json}.
 */
public record OrderEvent(String id, String type, Instant timestamp, String accountId, Data data) {

    public record Data(UUID orderId, String status, long amountCents, int version) {
    }

    static OrderEvent of(String type, Order order, Instant now) {
        return new OrderEvent("evt_" + UUID.randomUUID(), type, now, order.accountId(),
                new Data(order.id(), order.status(), order.amountCents(), order.version()));
    }
}
