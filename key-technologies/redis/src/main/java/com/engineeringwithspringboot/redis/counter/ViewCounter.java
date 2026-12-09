package com.engineeringwithspringboot.redis.counter;

/** Episode 1: count product page views. Many requests view the same product at once. */
public interface ViewCounter {

    static String key(String productId) {
        return "views:product:" + productId;
    }

    void view(String productId);
}
