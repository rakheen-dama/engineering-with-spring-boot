package com.engineeringwithspringboot.showcase.digitalwallet.wallet.support;

import java.security.SecureRandom;

/** Random ids with a prefix that says what they name: {@code usr_}, {@code acc_}, {@code mv_}. Opaque to everyone else. */
public final class Ids {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";

    private Ids() {
    }

    public static String next(String prefix) {
        var id = new StringBuilder(prefix);
        for (int i = 0; i < 24; i++) {
            id.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return id.toString();
    }
}
