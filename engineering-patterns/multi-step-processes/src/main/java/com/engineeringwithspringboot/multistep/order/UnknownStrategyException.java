package com.engineeringwithspringboot.multistep.order;

public class UnknownStrategyException extends RuntimeException {

    public UnknownStrategyException(String key) {
        super("Unknown strategy: " + key);
    }
}
