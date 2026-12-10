package com.engineeringwithspringboot.cdc.warehouse;

/**
 * Episode 4: copy the product catalog into the analytics warehouse ({@code warehouse.product_history}),
 * one row per product version, plus a tombstone row when a product is deleted.
 */
public interface WarehouseLoad {

    /** The name rows are stored under in product_history.loaded_by. */
    String name();

    /** One scheduled load, for strategies that have one (the nightly batch). */
    default void load() {
    }
}
