package com.engineeringwithspringboot.showcase.youtube.video.support;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Pattern;

/** Where a list's next page starts, opaque to clients: the list's name and the last row's time and id, in base64. */
public record Cursor(Instant at, UUID id) {

    private static final Pattern POSITION = Pattern.compile("([0-9]{1,17}):([0-9a-f-]{36})");
    /** Before every row: the first page. */
    private static final Cursor START = new Cursor(Instant.parse("9999-01-01T00:00:00Z"), new UUID(-1, -1));
    private static final Cursor OLDEST = new Cursor(Instant.EPOCH, new UUID(0, 0));

    public static String of(String list, Instant at, UUID id) {
        var micros = ChronoUnit.MICROS.between(Instant.EPOCH, at);
        return Base64.getUrlEncoder().withoutPadding().encodeToString((list + ":" + micros + ":" + id).getBytes(UTF_8));
    }

    /** For a list that runs backwards in time: from its newest row on, or from where {@code cursor} says. */
    public static Cursor read(String list, String cursor) {
        return cursor == null || cursor.isEmpty() ? START : parse(list, cursor, "cursor");
    }

    /** For a list that runs forwards: from its oldest row on, or from where {@code after} says. */
    public static Cursor after(String list, String after) {
        return after == null || after.isEmpty() ? OLDEST : parse(list, after, "after");
    }

    /** One that this list didn't give out is refused. */
    private static Cursor parse(String list, String cursor, String field) {
        String text;
        try {
            text = new String(Base64.getUrlDecoder().decode(cursor), UTF_8);
        } catch (IllegalArgumentException e) {
            throw refused(field);
        }
        if (text.startsWith(list + ":")) {
            var position = POSITION.matcher(text.substring(list.length() + 1));
            if (position.matches()) {
                var id = ClipId.read(position.group(2)).orElseThrow(() -> refused(field));
                return new Cursor(Instant.EPOCH.plus(Long.parseLong(position.group(1)), ChronoUnit.MICROS), id);
            }
        }
        throw refused(field);
    }

    private static InvalidInput refused(String field) {
        return new InvalidInput(field, "is not a cursor from this list");
    }
}
