package com.engineeringwithspringboot.scalingwrites.web;

public class UnknownStrategyException extends RuntimeException {

    public UnknownStrategyException(String name, java.util.Set<String> known) {
        super("Unknown strategy '" + name + "'. Known: " + new java.util.TreeSet<>(known));
    }
}
