package com.engineeringwithspringboot.multistep.choreography;

import java.util.UUID;

/** Something that happened to an order. Workers react to these; nobody coordinates them. */
public record OrderEvent(UUID eventId, long orderId, Type type) {

    public enum Type {
        ORDER_PLACED,
        PAYMENT_CHARGED,
        INVENTORY_RESERVED,
        INVENTORY_FAILED,
        LABEL_CREATED,
        LABEL_FAILED,
        CONFIRMATION_SENT,
        // compensation flows the same way, backwards
        INVENTORY_RELEASED,
        PAYMENT_REFUNDED
    }

    public static OrderEvent of(long orderId, Type type) {
        return new OrderEvent(UUID.randomUUID(), orderId, type);
    }
}
