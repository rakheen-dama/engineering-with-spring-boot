package com.engineeringwithspringboot.showcase.paymentsystem.vault.cards;

/** What can be told from a card number's digits, and how one is kept out of a text. */
public final class CardNumbers {

    static final String MASK = "[card number]";
    private static final int SHORTEST_MASKED = 12;      // the shortest the vault takes
    private static final int LONGEST = 19;

    private CardNumbers() {
    }

    /** The check digit: catches every single mistyped digit. */
    public static boolean luhn(CharSequence digits) {
        int sum = 0;
        for (int i = 0; i < digits.length(); i++) {
            int digit = digits.charAt(digits.length() - 1 - i) - '0';
            if (i % 2 == 1) {
                digit = digit > 4 ? digit * 2 - 9 : digit * 2;
            }
            sum += digit;
        }
        return sum % 10 == 0;
    }

    static String brand(String number) {
        int first2 = Integer.parseInt(number.substring(0, 2));
        int first4 = Integer.parseInt(number.substring(0, 4));
        if (number.charAt(0) == '4') {
            return "visa";
        }
        if (first2 >= 51 && first2 <= 55 || first4 >= 2221 && first4 <= 2720) {
            return "mastercard";
        }
        return first2 == 34 || first2 == 37 ? "amex" : "unknown";
    }

    /**
     * {@code text} without anything that looks like a card number: 12 to 19 digits that pass the Luhn check, in one
     * piece or in groups with a space or a dash between them. Trace and span ids are left as they are.
     */
    public static String mask(String text) {
        var masked = new StringBuilder();
        int copied = 0;
        for (int i = 0; i < text.length(); ) {
            if (!isDigit(text, i)) {
                i++;
                continue;
            }
            int end = isDigit(text, i - 1) || inTraceId(text, i) ? -1 : cardNumberEnd(text, i);
            if (end < 0) {
                i++;
                continue;
            }
            masked.append(text, copied, i).append(MASK);
            copied = end;
            i = end;
        }
        return copied == 0 ? text : masked.append(text, copied, text.length()).toString();
    }

    /** Where the longest card number that starts at {@code start} ends, or -1. */
    private static int cardNumberEnd(String text, int start) {
        var digits = new StringBuilder();
        int end = -1;
        for (int i = start; i < text.length() && digits.length() <= LONGEST; i++) {
            if (isDigit(text, i)) {
                digits.append(text.charAt(i));
                if (digits.length() >= SHORTEST_MASKED && digits.length() <= LONGEST && !isDigit(text, i + 1)
                        && luhn(digits)) {
                    end = i + 1;
                }
            } else if (" -".indexOf(text.charAt(i)) < 0 || !isDigit(text, i + 1)) {
                break;
            }
        }
        return end;
    }

    /** In a word of its own of 16 or 32 hex digits, with a letter among them. */
    private static boolean inTraceId(String text, int at) {
        int from = at;
        int to = at;
        while (isHex(text, from - 1)) {
            from--;
        }
        while (isHex(text, to)) {
            to++;
        }
        return (to - from == 16 || to - from == 32) && !isLetter(text, from - 1) && !isLetter(text, to)
                && text.substring(from, to).chars().anyMatch(c -> c >= 'a' && c <= 'f');
    }

    private static boolean isDigit(String text, int at) {
        return at >= 0 && at < text.length() && text.charAt(at) >= '0' && text.charAt(at) <= '9';
    }

    private static boolean isLetter(String text, int at) {
        return at >= 0 && at < text.length() && Character.isLetter(text.charAt(at));
    }

    private static boolean isHex(String text, int at) {
        return isDigit(text, at) || at >= 0 && at < text.length() && text.charAt(at) >= 'a' && text.charAt(at) <= 'f';
    }
}
