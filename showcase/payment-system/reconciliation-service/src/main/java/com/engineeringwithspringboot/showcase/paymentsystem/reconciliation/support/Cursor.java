package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.util.Base64;
import java.util.regex.Pattern;

/** Where a list's next page starts, opaque to clients: base64 of the list's name and the last row's position. */
public final class Cursor {

    private static final Pattern POSITION = Pattern.compile("([0-9]{1,18})(?::([ -~]{1,200}))?");

    /** A row's number (an id, or a time in microseconds), and what tells two with the same number apart. */
    public record Position(long number, String tie) {
    }

    private Cursor() {
    }

    public static String of(String list, long number) {
        return encode(list + ":" + number);
    }

    public static String of(String list, long number, String tie) {
        return encode(list + ":" + number + ":" + tie);
    }

    private static String encode(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(UTF_8));
    }

    /** Null for no cursor; one that this list didn't give out is refused. */
    public static Position read(String list, String cursor) {
        if (cursor == null) {
            return null;
        }
        String text;
        try {
            text = new String(Base64.getUrlDecoder().decode(cursor), UTF_8);
        } catch (IllegalArgumentException e) {
            throw refused();
        }
        if (text.startsWith(list + ":")) {
            var position = POSITION.matcher(text.substring(list.length() + 1));
            if (position.matches()) {
                return new Position(Long.parseLong(position.group(1)), position.group(2));
            }
        }
        throw refused();
    }

    /** For a list ordered by id, newest first: read only ids below this. */
    public static long before(String list, String cursor) {
        var position = read(list, cursor);
        return position == null ? Long.MAX_VALUE : position.number();
    }

    private static InvalidInput refused() {
        return new InvalidInput("cursor", "is not a cursor from this list");
    }
}
