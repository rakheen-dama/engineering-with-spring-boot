package com.engineeringwithspringboot.cdc.web;

import java.util.Set;

public class UnknownStrategyException extends RuntimeException {

    UnknownStrategyException(String name, Set<String> known) {
        super("unknown strategy '" + name + "', expected one of " + known);
    }
}
