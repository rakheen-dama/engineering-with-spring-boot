package com.engineeringwithspringboot.temporal.orders;

public record OrderRequest(String orderId, String sku, long amountCents) {
}
