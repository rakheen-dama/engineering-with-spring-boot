package com.engineeringwithspringboot.showcase.digitalwallet.funding.support;

/** Cents as people read them: 7000 is 70.00. */
public final class Money {

    private Money() {
    }

    public static String text(long cents) {
        return cents / 100 + "." + String.format("%02d", cents % 100);
    }
}
