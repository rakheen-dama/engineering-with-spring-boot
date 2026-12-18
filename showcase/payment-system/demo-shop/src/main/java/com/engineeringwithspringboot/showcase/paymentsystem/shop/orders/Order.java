package com.engineeringwithspringboot.showcase.paymentsystem.shop.orders;

/** {@code status}: awaiting_card, processing, declined or paid. */
public record Order(String id, String paymentIntent, long amount, String currency, String status, String declineCode) {
}
