package com.engineeringwithspringboot.multistep.external;

/** The service is having a bad moment. The same call may well work later. */
public class TransientFailure extends RuntimeException {

    public TransientFailure(String message) {
        super(message);
    }
}
