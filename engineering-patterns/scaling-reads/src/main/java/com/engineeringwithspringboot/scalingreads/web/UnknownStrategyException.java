package com.engineeringwithspringboot.scalingreads.web;

public class UnknownStrategyException extends RuntimeException {

    public UnknownStrategyException(String strategy) {
        super("Unknown strategy: " + strategy);
    }
}
