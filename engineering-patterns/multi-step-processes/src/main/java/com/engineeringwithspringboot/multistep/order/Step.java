package com.engineeringwithspringboot.multistep.order;

import com.engineeringwithspringboot.multistep.support.Action;

/** The forward steps of fulfilling an order, in order. */
public enum Step {
    CHARGE,
    RESERVE,
    LABEL,
    /** Episode 5: wait for a warehouse worker to pick the item. Only for orders that need it. */
    PICK,
    EMAIL,
    DONE;

    public Step next(boolean pickRequired) {
        return switch (this) {
            case CHARGE -> RESERVE;
            case RESERVE -> LABEL;
            case LABEL -> pickRequired ? PICK : EMAIL;
            case PICK -> EMAIL;
            case EMAIL, DONE -> DONE;
        };
    }

    /** The step before this one that has something to undo, or null if there is none. */
    public Step previousUndoable() {
        return switch (this) {
            case CHARGE -> null;
            case RESERVE -> CHARGE;
            case LABEL -> RESERVE;
            case PICK, EMAIL, DONE -> LABEL;
        };
    }

    public Action action() {
        return switch (this) {
            case CHARGE -> Action.CHARGE;
            case RESERVE -> Action.RESERVE;
            case LABEL -> Action.LABEL;
            case EMAIL -> Action.EMAIL;
            case PICK, DONE -> throw new IllegalStateException(this + " has no side effect");
        };
    }

    public Action undoAction() {
        return switch (this) {
            case CHARGE -> Action.REFUND;
            case RESERVE -> Action.RELEASE;
            case LABEL -> Action.VOID_LABEL;
            case PICK, EMAIL, DONE -> throw new IllegalStateException(this + " has nothing to undo");
        };
    }
}
