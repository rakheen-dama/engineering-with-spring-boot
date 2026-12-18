package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support;

/** Input that bean validation can't judge by itself (two fields together, or against what is stored): a 400. */
public class InvalidInput extends RuntimeException {

    private final String field;

    public InvalidInput(String field, String message) {
        super(message, null, false, false);
        this.field = field;
    }

    public String field() {
        return field;
    }
}
