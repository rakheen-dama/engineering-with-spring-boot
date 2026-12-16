package com.engineeringwithspringboot.digitalwallet.wallet.ledger;

/**
 * One side of a movement of money: {@code amount} cents added to (credit) or taken from (debit) an account.
 * {@code refund}: a compensating credit, money given back. It lands even on a frozen account (a freeze stops new
 * money coming in, not a payer's own money coming back), or a compensation could never finish.
 */
public record Leg(String account, long amount, boolean refund) {

    public static Leg debit(String account, long amount) {
        return new Leg(account, -amount, false);
    }

    public static Leg credit(String account, long amount) {
        return new Leg(account, amount, false);
    }

    public static Leg refund(String account, long amount) {
        return new Leg(account, amount, true);
    }

    public boolean isDebit() {
        return amount < 0;
    }
}
