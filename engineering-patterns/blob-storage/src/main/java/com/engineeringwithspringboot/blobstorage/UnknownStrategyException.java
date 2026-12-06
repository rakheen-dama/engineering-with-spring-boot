package com.engineeringwithspringboot.blobstorage;

import java.util.Set;

public class UnknownStrategyException extends RuntimeException {

    public UnknownStrategyException(String name, Set<String> available) {
        super("Unknown strategy '%s'. Available: %s".formatted(name, available));
    }
}
