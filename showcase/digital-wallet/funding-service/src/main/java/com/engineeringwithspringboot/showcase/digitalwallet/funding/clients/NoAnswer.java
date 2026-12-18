package com.engineeringwithspringboot.showcase.digitalwallet.funding.clients;

/** A service couldn't be reached, was too slow, or said nothing usable: what was asked may or may not have happened. */
public class NoAnswer extends RuntimeException {

    NoAnswer(String message) {
        super(message, null, false, false);
    }
}
