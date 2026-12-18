package com.engineeringwithspringboot.showcase.paymentsystem.gateway.web;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds card numbers where none belongs: 12 to 19 digits that pass the Luhn check, in one piece or in
 * groups. Digits inside a longer word are part of an id ({@code pi_...}), not a card.
 */
final class CardNumbers {

    private static final Pattern DIGITS = Pattern.compile("(?<![0-9A-Za-z_])[0-9](?:(?:[ +-]|%20)?[0-9]){11,18}(?![0-9A-Za-z_])");

    private CardNumbers() {
    }

    static boolean in(String text) {
        return DIGITS.matcher(text).results().anyMatch(found -> luhn(found.group()));
    }

    static String mask(String text) {
        return DIGITS.matcher(text).replaceAll(found ->
                luhn(found.group()) ? "[card number]" : Matcher.quoteReplacement(found.group()));
    }

    private static boolean luhn(String written) {
        var digits = written.replace("%20", "").replaceAll("[^0-9]", "");
        int sum = 0;
        for (int i = 0; i < digits.length(); i++) {
            int digit = digits.charAt(digits.length() - 1 - i) - '0';
            sum += i % 2 == 0 ? digit : digit > 4 ? digit * 2 - 9 : digit * 2;
        }
        return sum % 10 == 0;
    }
}
