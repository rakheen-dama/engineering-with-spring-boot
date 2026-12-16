package com.engineeringwithspringboot.paymentsystem.systemtests.support;

/** The network stand-in's test cards (the numbers Stripe documents for testing). */
public final class Cards {

    public static final String APPROVED = "4242424242424242";
    public static final String DECLINED = "4000000000000002";
    public static final String INSUFFICIENT_FUNDS = "4000000000009995";

    private Cards() {
    }

    /** A card no other test uses (Luhn-valid, approved): a test that looks for its number finds only its own. */
    public static String unique() {
        var digits = new StringBuilder("4242");
        var random = java.util.concurrent.ThreadLocalRandom.current();
        while (digits.length() < 15) {
            digits.append(random.nextInt(10));
        }
        int sum = 0;
        for (int i = 0; i < 15; i++) {
            int d = digits.charAt(14 - i) - '0';
            if (i % 2 == 0) {
                d *= 2;
                if (d > 9) {
                    d -= 9;
                }
            }
            sum += d;
        }
        var number = digits.append((10 - sum % 10) % 10).toString();
        return number.endsWith("0002") || number.endsWith("9995") ? unique() : number;
    }
}
