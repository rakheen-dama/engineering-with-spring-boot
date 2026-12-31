package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

/** What has ever been counted, skipped and written, on one shard or on all. */
record Tally(long loans, long repeats, long rowUpdates) {

    static final Tally NOTHING = new Tally(0, 0, 0);

    Tally plus(Tally other) {
        return new Tally(loans + other.loans, repeats + other.repeats, rowUpdates + other.rowUpdates);
    }

    Tally minus(Tally other) {
        return new Tally(loans - other.loans, repeats - other.repeats, rowUpdates - other.rowUpdates);
    }
}
