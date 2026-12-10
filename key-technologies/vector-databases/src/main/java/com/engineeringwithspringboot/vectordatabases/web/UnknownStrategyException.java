package com.engineeringwithspringboot.vectordatabases.web;

import java.util.Set;

public class UnknownStrategyException extends RuntimeException {

    public UnknownStrategyException(String name, Set<String> known) {
        super("Unknown strategy: " + name + " (try one of " + known + ")");
    }
}
