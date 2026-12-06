package com.engineeringwithspringboot.multistep.order;

/**
 * One way of running the multi-step order process. Every strategy is a Spring bean
 * named by its URL key ({@code ?strategy=saga}).
 */
public interface FulfillmentStrategy {

    /**
     * Fulfil an order that has just been saved. Some strategies finish before this
     * returns; others only kick the process off.
     */
    void start(long orderId);

    /** Episode 5: can this strategy hold an order until the warehouse picks it? */
    default boolean waitsForPick() {
        return false;
    }

    /** Episode 5: the warehouse says the item has been picked. May arrive on any instance. */
    default void picked(long orderId) {
        throw new UnsupportedOperationException(getClass().getSimpleName() + " has no pick step");
    }
}
