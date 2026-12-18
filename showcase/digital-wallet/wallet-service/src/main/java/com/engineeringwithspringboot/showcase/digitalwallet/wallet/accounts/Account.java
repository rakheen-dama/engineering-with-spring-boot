package com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts;

/**
 * Whose money it is. {@code userId} and {@code handle} are null for the wallet's own accounts.
 *
 * @param parts how many rows its balance is split over: 1 for a person, {@link #SPLIT} for an account everyone pays
 */
public record Account(String id, Kind kind, String userId, String handle, String name, int parts) {

    public enum Kind { PERSON, SHOP, WALLET }

    /** Payments into an account that don't wait for each other. */
    public static final int SPLIT = 8;

    /** Minus what came in from cards. */
    public static final Account FUNDING = wallets("sys:funding", "Money from cards");
    public static final Account ON_HOLD = wallets("sys:on-hold", "On hold for cash-outs");
    public static final Account PAID_OUT = wallets("sys:paid-out", "Paid out to banks");

    private static Account wallets(String id, String name) {
        return new Account(id, Kind.WALLET, null, null, name, SPLIT);
    }

    /** The wallet's own accounts are the other side of the outside world, and may go below zero. */
    public boolean walletsOwn() {
        return kind == Kind.WALLET;
    }

    public boolean split() {
        return parts > 1;
    }
}
