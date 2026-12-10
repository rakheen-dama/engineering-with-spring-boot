package com.engineeringwithspringboot.datamodeling.snapshots;

/** Episode 4b: products with a current price, and orders whose total is what the buyer paid. */
public interface Orders {

    long createProduct(String name, int priceCents);

    /** A one-line order; returns its id. An unknown product is {@link com.engineeringwithspringboot.datamodeling.web.NotFound}. */
    long placeOrder(long productId, int quantity);

    void changePrice(long productId, int priceCents);

    long totalCents(long orderId);

    String schema();
}
