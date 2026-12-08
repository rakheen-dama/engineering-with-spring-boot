package com.engineeringwithspringboot.elasticsearch.web;

public class UnknownStrategyException extends RuntimeException {

    public UnknownStrategyException(String name) {
        super("Unknown strategy: " + name);
    }
}
