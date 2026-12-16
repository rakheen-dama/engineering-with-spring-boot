package com.engineeringwithspringboot.paymentsystem.vault;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Cards by token, their numbers encrypted with the data key. */
@Repository
public class Cards {

    /** A card as the vault holds it in memory, for the length of one request. */
    public record Card(String token, String merchantId, String number, int expMonth, int expYear, String last4,
                       String brand) {
        @Override
        public String toString() {
            return "Card[" + token + ", **** " + last4 + "]";
        }
    }

    public record CardDetails(String number, Integer expMonth, Integer expYear, String cvc) {
        @Override
        public String toString() {
            return "CardDetails[****]";
        }
    }

    private static final char[] ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz".toCharArray();

    private final JdbcClient jdbc;
    private final DataKey dataKey;
    private final SecureRandom random = new SecureRandom();

    Cards(JdbcClient jdbc, DataKey dataKey) {
        this.jdbc = jdbc;
        this.dataKey = dataKey;
    }

    /** Validates and stores a card; returns it with its new token. The CVC is checked for shape and dropped. */
    public Card tokenize(String merchantId, CardDetails details) {
        var number = details.number() == null ? "" : details.number().replaceAll("[ -]", "");
        if (!number.matches("\\d{12,19}") || !luhn(number)) {
            throw new BadCard("card number is invalid");
        }
        if (details.expMonth() == null || details.expMonth() < 1 || details.expMonth() > 12 || details.expYear() == null) {
            throw new BadCard("expiry is invalid");
        }
        if (java.time.YearMonth.of(details.expYear(), details.expMonth())
                .isBefore(java.time.YearMonth.now(java.time.ZoneOffset.UTC))) {
            throw new BadCard("card has expired");
        }
        if (details.cvc() != null && !details.cvc().matches("\\d{3,4}")) {
            throw new BadCard("cvc is invalid");
        }
        var card = new Card(token(), merchantId, number, details.expMonth(), details.expYear(),
                number.substring(number.length() - 4), brand(number));
        var sealed = dataKey.seal(number.getBytes(StandardCharsets.UTF_8));
        jdbc.sql("""
                INSERT INTO cards (token, merchant_id, pan_ciphertext, pan_nonce, last4, brand, exp_month, exp_year)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(card.token(), merchantId, sealed.ciphertext(), sealed.nonce(), card.last4(), card.brand(),
                        card.expMonth(), card.expYear())
                .update();
        return card;
    }

    /** The card behind a token, if it belongs to {@code merchantId}: a token is only good for the merchant it was made for. */
    public Optional<Card> find(String merchantId, String token) {
        record Row(String token, String merchantId, byte[] panCiphertext, byte[] panNonce, int expMonth, int expYear,
                   String last4, String brand) {
        }
        return jdbc.sql("SELECT token, merchant_id, pan_ciphertext, pan_nonce, exp_month, exp_year, last4, brand FROM cards WHERE token = ? AND merchant_id = ?")
                .params(token, merchantId).query(Row.class).optional()
                .map(r -> new Card(r.token(), r.merchantId(),
                        new String(dataKey.open(r.panCiphertext(), r.panNonce()), StandardCharsets.UTF_8),
                        r.expMonth(), r.expYear(), r.last4(), r.brand()));
    }

    private String token() {
        var chars = new char[24];
        for (int i = 0; i < chars.length; i++) {
            chars[i] = ALPHABET[random.nextInt(ALPHABET.length)];
        }
        return "tok_" + new String(chars);
    }

    static boolean luhn(String number) {
        int sum = 0;
        for (int i = 0; i < number.length(); i++) {
            int digit = number.charAt(number.length() - 1 - i) - '0';
            if (i % 2 == 1) {
                digit *= 2;
                if (digit > 9) {
                    digit -= 9;
                }
            }
            sum += digit;
        }
        return sum % 10 == 0;
    }

    private static String brand(String number) {
        return switch (number.charAt(0)) {
            case '4' -> "visa";
            case '5', '2' -> "mastercard";
            case '3' -> "amex";
            default -> "unknown";
        };
    }
}
