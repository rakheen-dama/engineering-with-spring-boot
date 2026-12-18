package com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger;

import java.util.Locale;

/** Every way money moves, and between whom. Money comes from and goes to the outside world through the wallet's own accounts. */
public enum Kind {
    /** A person or shop pays another. */
    TRANSFER,
    /** {@code sys:funding} → its owner: the network charged a card. */
    TOP_UP,
    /** Its owner → {@code sys:on-hold}: a cash-out begins, and the money can't be spent meanwhile. */
    CASH_OUT_HOLD,
    /** {@code sys:on-hold} → {@code sys:paid-out}: the bank has it. */
    CASH_OUT_PAID,
    /** {@code sys:on-hold} → its owner: the bank said no. */
    CASH_OUT_GIVEN_BACK,
    /** {@code sys:paid-out} → its owner: the bank had it, and sent it back. */
    CASH_OUT_RETURNED;

    /** As the database, the API and the event say it. */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Kind of(String key) {
        return valueOf(key.toUpperCase(Locale.ROOT));
    }
}
