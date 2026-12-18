package com.engineeringwithspringboot.showcase.digitalwallet.funding.requests;

import java.util.Locale;

/** Where a top-up or cash-out stands (contracts/README.md, "Top-ups and cash-outs"). */
public enum Status {
    PENDING(true), CREDITED(false), DECLINED(false),
    REQUESTED(true), ON_HOLD(true), SENT(true), UNCONFIRMED(true), PAID(false), GIVEN_BACK(false), RETURNED(false),
    REFUSED(false),
    NEEDS_PERSON(false);

    private final boolean open;

    Status(boolean open) {
        this.open = open;
    }

    /** We are still finding out how it ends. */
    public boolean open() {
        return open;
    }

    /** As the database and the API say it, e.g. {@code on_hold}. */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    static Status of(String key) {
        return valueOf(key.toUpperCase(Locale.ROOT));
    }
}
