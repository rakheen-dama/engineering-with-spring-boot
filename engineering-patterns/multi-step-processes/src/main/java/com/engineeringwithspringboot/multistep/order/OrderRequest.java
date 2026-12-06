package com.engineeringwithspringboot.multistep.order;

/**
 * The body of {@code POST /orders}. {@code pickRequired} (default false) and
 * {@code customerId} (episode 9; default "guest") are optional. {@code pickRequired}
 * is a {@code Boolean} because Jackson 3 refuses to turn a missing field into a
 * primitive {@code boolean} ({@code FAIL_ON_NULL_FOR_PRIMITIVES} is on by default).
 */
public record OrderRequest(String sku, int quantity, long amountCents, Boolean pickRequired, String customerId) {

    public static final String GUEST = "guest";

    public OrderRequest {
        if (sku == null || sku.isBlank() || quantity <= 0 || amountCents <= 0) {
            throw new IllegalArgumentException("sku, a positive quantity and a positive amount are required");
        }
        pickRequired = Boolean.TRUE.equals(pickRequired);
        if (customerId == null || customerId.isBlank()) {
            customerId = GUEST;
        }
        if (!customerId.matches("[A-Za-z0-9_-]{1,64}")) {
            // It becomes part of a workflow id: keep it short and boring.
            throw new IllegalArgumentException("customerId must be 1-64 letters, digits, '-' or '_'");
        }
    }

    public OrderRequest(String sku, int quantity, long amountCents, boolean pickRequired) {
        this(sku, quantity, amountCents, pickRequired, null);
    }
}
