package com.engineeringwithspringboot.showcase.digitalwallet.funding.requests;

/** Top-ups and cash-outs are the same kind of record with other states; each has a table of its own. */
public enum Kind {
    TOP_UP("top_ups", "tu_"), CASH_OUT("cash_outs", "co_");

    private final String table;
    private final String prefix;

    Kind(String table, String prefix) {
        this.table = table;
        this.prefix = prefix;
    }

    String table() {
        return table;
    }

    public String prefix() {
        return prefix;
    }
}
