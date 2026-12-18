package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.stream;

/** A record of the stream that no retry will make usable. Says what is wrong with it, never what is in it. */
class UnusableRecord extends RuntimeException {

    UnusableRecord(String message) {
        super(message, null, false, false);
    }
}
