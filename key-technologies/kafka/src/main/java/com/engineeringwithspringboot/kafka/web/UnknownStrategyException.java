package com.engineeringwithspringboot.kafka.web;

public class UnknownStrategyException extends RuntimeException {

    public UnknownStrategyException(String name) {
        super("Unknown strategy: " + name);
    }
}
