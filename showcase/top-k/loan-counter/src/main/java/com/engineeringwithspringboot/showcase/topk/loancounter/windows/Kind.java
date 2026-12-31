package com.engineeringwithspringboot.showcase.topk.loancounter.windows;

import java.util.Locale;

/** A stretch of time that loans are added up over, and where: the table, its column with the start, its name in window_totals. */
public enum Kind {

    MINUTE, HOUR, DAY, MONTH, EVER;

    /** In {@code window_totals}, and the name of the column with the start; {@link #EVER} has no such column. */
    public String text() {
        return name().toLowerCase(Locale.ROOT);
    }

    public String table() {
        return this == EVER ? "loans_ever" : "loans_by_" + text();
    }
}
