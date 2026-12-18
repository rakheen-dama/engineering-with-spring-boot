package com.engineeringwithspringboot.showcase.contention.app.support;

/** A buyer is a name: there are no accounts and no authentication (README, known limits). */
public final class Buyers {

    public static final String PATTERN = "[a-z0-9][a-z0-9_-]{0,39}";
    public static final String MESSAGE = "must be 1 to 40 of a-z, 0-9, _ and -, starting with a letter or digit";

    private Buyers() {
    }
}
