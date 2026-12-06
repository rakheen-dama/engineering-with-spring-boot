package com.engineeringwithspringboot.contention.inventory;

public sealed interface ReserveResult {

    record Reserved(long holdId) implements ReserveResult {
    }

    record OutOfStock() implements ReserveResult {
    }
}
