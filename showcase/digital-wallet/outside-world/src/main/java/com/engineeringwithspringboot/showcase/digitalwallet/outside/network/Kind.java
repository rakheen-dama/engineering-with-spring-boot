package com.engineeringwithspringboot.showcase.digitalwallet.outside.network;

import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Refused.Code;

/** The two things the network does. They work alike, in a table each. */
public enum Kind {

    CHARGE("charges", "ch_", Code.CHARGE_REFUSED, "that is no card here"),
    PAYOUT("payouts", "po_", Code.PAYOUT_REFUSED, "that is no bank here");

    final String table;
    final String prefix;
    final Code refused;
    final String why;

    Kind(String table, String prefix, Code refused, String why) {
        this.table = table;
        this.prefix = prefix;
        this.refused = refused;
        this.why = why;
    }

    boolean takes(PaymentMethod method) {
        return method.card() == (this == CHARGE);
    }
}
