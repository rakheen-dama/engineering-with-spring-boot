package com.engineeringwithspringboot.contention;

import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

public class UnknownStrategyException extends RuntimeException {

    public UnknownStrategyException(String requested, Set<String> available) {
        super("Unknown strategy '%s'. Available: %s".formatted(requested, new TreeSet<>(available)));
    }

    /** Looks up a strategy bean by name, or explains what exists. */
    public static <T> T lookup(Map<String, T> strategies, String name) {
        var strategy = strategies.get(name);
        if (strategy == null) {
            throw new UnknownStrategyException(name, strategies.keySet());
        }
        return strategy;
    }
}
