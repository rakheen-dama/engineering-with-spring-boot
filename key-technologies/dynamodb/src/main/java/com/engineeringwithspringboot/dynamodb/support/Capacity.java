package com.engineeringwithspringboot.dynamodb.support;

import java.util.List;
import software.amazon.awssdk.services.dynamodb.model.ConsumedCapacity;

/** Capacity units out of a {@link ConsumedCapacity}, which is null when the request didn't ask for it. */
public final class Capacity {

    public static double units(ConsumedCapacity consumed) {
        return consumed == null || consumed.capacityUnits() == null ? 0 : consumed.capacityUnits();
    }

    /** Batch and transaction calls report one entry per table. */
    public static double units(List<ConsumedCapacity> consumed) {
        return consumed == null ? 0 : consumed.stream().mapToDouble(Capacity::units).sum();
    }

    /** Units charged to the base table alone, from {@code ReturnConsumedCapacity.INDEXES}. */
    public static double table(ConsumedCapacity consumed) {
        return consumed == null || consumed.table() == null ? 0 : consumed.table().capacityUnits();
    }

    private Capacity() {
    }
}
