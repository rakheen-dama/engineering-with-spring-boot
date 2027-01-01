package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** Of a sheet (contracts/counting.md, "Status"). */
enum Status {

    /** Loans of it can still come in. */
    OPEN,
    /** None can. */
    FINAL,
    /** Some are missing. Nothing in this app ends that. */
    INCOMPLETE;

    @JsonValue
    String text() {
        return name().toLowerCase(Locale.ROOT);
    }
}
