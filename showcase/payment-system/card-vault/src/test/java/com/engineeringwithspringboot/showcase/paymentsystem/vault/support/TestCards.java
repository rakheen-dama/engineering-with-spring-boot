package com.engineeringwithspringboot.showcase.paymentsystem.vault.support;

import java.util.concurrent.ThreadLocalRandom;

public final class TestCards {

    private TestCards() {
    }

    /** A valid 16-digit number used nowhere else. */
    public static String fresh() {
        var first15 = "4" + String.format("%014d", ThreadLocalRandom.current().nextLong(100_000_000_000_000L));
        int sum = 0;
        for (int i = 0; i < 15; i++) {
            int digit = first15.charAt(i) - '0';
            int doubled = digit * 2 > 9 ? digit * 2 - 9 : digit * 2;
            sum += i % 2 == 0 ? doubled : digit;
        }
        return first15 + (10 - sum % 10) % 10;
    }

    public static String grouped(String number) {
        return number.replaceAll("(.{4})(?=.)", "$1 ");
    }
}
