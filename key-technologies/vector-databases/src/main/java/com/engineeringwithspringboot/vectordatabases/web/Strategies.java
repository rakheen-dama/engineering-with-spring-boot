package com.engineeringwithspringboot.vectordatabases.web;

import java.util.Map;

/** Picks the bean whose name is the {@code ?strategy=} value. */
public final class Strategies {

    private Strategies() {
    }

    public static <T> T pick(Map<String, T> strategies, String name) {
        var strategy = strategies.get(name);
        if (strategy == null) throw new UnknownStrategyException(name, strategies.keySet());
        return strategy;
    }
}
