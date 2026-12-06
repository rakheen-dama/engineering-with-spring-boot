package com.engineeringwithspringboot.contention.support;

public class RetriesExhaustedException extends RuntimeException {

    public RetriesExhaustedException(int attempts, Throwable lastFailure) {
        super("Gave up after %d attempts".formatted(attempts), lastFailure);
    }
}
