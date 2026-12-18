package com.engineeringwithspringboot.showcase.paymentsystem.payments.support;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** Random ids with a prefix that says what they name ({@code pi_...}, {@code tx_...}), and SHA-256. */
public final class Ids {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final Pattern INTENT = Pattern.compile("pi_[0-9A-Za-z]{24}");
    private static final Pattern TRANSACTION = Pattern.compile("tx_[0-9A-Za-z]{24}");

    private Ids() {
    }

    public static String next(String prefix) {
        return prefix + random(24);
    }

    public static String random(int length) {
        var text = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            text.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return text.toString();
    }

    /** An id of another shape names nothing: 404, without asking the database. */
    public static String intent(String id) {
        return known(INTENT, id, "payment");
    }

    public static String transaction(String id) {
        return known(TRANSACTION, id, "transaction");
    }

    private static String known(Pattern shape, String id, String what) {
        if (!shape.matcher(id).matches()) {
            throw new NotFound("no such " + what);
        }
        return id;
    }

    public static String sha256(String head, byte[] body) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(head.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest(body));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
