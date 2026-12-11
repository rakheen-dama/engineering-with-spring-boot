package com.engineeringwithspringboot.cassandra.web;

import java.util.Set;
import java.util.TreeSet;

public class UnknownStrategyException extends RuntimeException {

    public UnknownStrategyException(String name, Set<String> known) {
        super("Unknown strategy: " + name + " (try one of " + new TreeSet<>(known) + ")");
    }
}
