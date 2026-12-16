package com.engineeringwithspringboot.digitalwallet.wallet.ledger;

/** One side of a movement of money: {@code amount} cents added to (credit) or taken from (debit) an account. */
public record Leg(String account, long amount) {

    public static Leg debit(String account, long amount) {
        return new Leg(account, -amount);
    }

    public static Leg credit(String account, long amount) {
        return new Leg(account, amount);
    }

    public boolean isDebit() {
        return amount < 0;
    }
}
