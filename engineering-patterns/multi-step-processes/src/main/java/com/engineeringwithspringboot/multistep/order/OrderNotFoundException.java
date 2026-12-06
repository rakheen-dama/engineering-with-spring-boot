package com.engineeringwithspringboot.multistep.order;

public class OrderNotFoundException extends RuntimeException {

    public OrderNotFoundException(long id) {
        super("No order " + id);
    }
}
