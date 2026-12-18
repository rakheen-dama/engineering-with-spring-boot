package com.engineeringwithspringboot.showcase.digitalwallet.funding.requests;

import java.util.Locale;

/** How an outcome was learned: an event made us ask, the clock did, or the answer to the request itself said it. */
public enum LearnedBy {
    EVENT, LOOKUP, ANSWER;

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
