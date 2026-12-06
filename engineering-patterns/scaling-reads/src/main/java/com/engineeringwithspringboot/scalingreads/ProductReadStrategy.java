package com.engineeringwithspringboot.scalingreads;

public interface ProductReadStrategy {

    ProductView getProduct(long productId);

    default void onProductUpdated(long productId) {}
}
