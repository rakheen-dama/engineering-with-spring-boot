package com.engineeringwithspringboot.multistep.loyalty;

public enum Tier {
    BRONZE, SILVER, GOLD;

    /** One point per whole euro spent. */
    public static long pointsFor(long amountCents) {
        return amountCents / 100;
    }

    public static Tier forPoints(long points) {
        if (points >= 5_000) {
            return GOLD;
        }
        return points >= 1_000 ? SILVER : BRONZE;
    }
}
