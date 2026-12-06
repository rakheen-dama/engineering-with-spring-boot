package com.engineeringwithspringboot.multistep.external;

/** Retrying will not help (out of stock, an address the courier refuses). Undo instead. */
public class PermanentFailure extends RuntimeException {

    public PermanentFailure(String message) {
        super(message);
    }
}
