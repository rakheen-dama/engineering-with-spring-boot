package com.engineeringwithspringboot.dynamodb.support;

import java.util.function.Function;

/**
 * What a read returned, plus what DynamoDB says it cost: {@code returned} is the response's {@code Count},
 * {@code scanned} its {@code ScannedCount} (items read before any filter), {@code capacity} the read capacity
 * units from {@code ReturnConsumedCapacity}. Summed over every page when a read pages.
 */
public record Read<T>(T value, int returned, int scanned, double capacity) {

    public <U> Read<U> map(Function<T, U> f) {
        return new Read<>(f.apply(value), returned, scanned, capacity);
    }
}
