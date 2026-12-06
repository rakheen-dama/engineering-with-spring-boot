package com.engineeringwithspringboot.multistep.order;

public enum OrderStatus {
    IN_PROGRESS,
    /** Episode 5: charged, reserved and labelled; waiting for the warehouse. */
    AWAITING_PICK,
    /** A step failed for good; undoing the steps that already happened. */
    COMPENSATING,
    COMPLETED,
    /** Every step that happened has been undone: the customer is back where they started. */
    COMPENSATED,
    /** Episodes 1-3 only: gave up, with no attempt to undo anything. */
    FAILED,
    /** A compensation kept failing. A person has to look at it. */
    NEEDS_ATTENTION;

    public boolean isFinished() {
        return this == COMPLETED || this == COMPENSATED || this == FAILED || this == NEEDS_ATTENTION;
    }
}
