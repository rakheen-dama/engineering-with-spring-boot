package com.engineeringwithspringboot.newsaggregator.ingestion.rss;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * RSS dates: "the Date and Time Specification of RFC 822", which is wider than Java's RFC 1123 formatter. The day
 * name is optional, seconds are optional, a year may have two digits (read as RFC 2822 says: 00-49 is 20xx, 50-99 is
 * 19xx), and the zone may be a name (UT, GMT, Z, EST, EDT, CST, CDT, MST, MDT, PST, PDT) or a +hhmm/-hhmm offset.
 */
public final class Rfc822 {

    /** [day name,] day month year hh:mm[:ss] zone. */
    private static final Pattern DATE = Pattern.compile("^(?:[A-Za-z]{3},\\s*)?(\\d{1,2})\\s+([A-Za-z]{3})"
            + "\\s+(\\d{4}|\\d{2})\\s+(\\d{2}):(\\d{2})(?::(\\d{2}))?\\s+(\\S+)$");
    private static final Map<String, Integer> MONTHS = Map.ofEntries(Map.entry("JAN", 1), Map.entry("FEB", 2),
            Map.entry("MAR", 3), Map.entry("APR", 4), Map.entry("MAY", 5), Map.entry("JUN", 6), Map.entry("JUL", 7),
            Map.entry("AUG", 8), Map.entry("SEP", 9), Map.entry("OCT", 10), Map.entry("NOV", 11), Map.entry("DEC", 12));
    private static final Map<String, String> ZONES = Map.ofEntries(Map.entry("UT", "+0000"), Map.entry("UTC", "+0000"),
            Map.entry("GMT", "+0000"), Map.entry("Z", "+0000"), Map.entry("EST", "-0500"), Map.entry("EDT", "-0400"),
            Map.entry("CST", "-0600"), Map.entry("CDT", "-0500"), Map.entry("MST", "-0700"), Map.entry("MDT", "-0600"),
            Map.entry("PST", "-0800"), Map.entry("PDT", "-0700"));

    private Rfc822() {
    }

    /** The instant, or null if it isn't an RFC 822 date. */
    public static Instant parse(String text) {
        if (text == null) {
            return null;
        }
        var m = DATE.matcher(text.trim());
        if (!m.matches()) {
            return null;
        }
        var month = MONTHS.get(m.group(2).toUpperCase(Locale.ROOT));
        var zone = ZONES.getOrDefault(m.group(7).toUpperCase(Locale.ROOT), m.group(7));
        if (month == null || !zone.matches("[+-]\\d{4}")) {
            return null;
        }
        int year = Integer.parseInt(m.group(3));
        if (m.group(3).length() == 2) {
            year += year < 50 ? 2000 : 1900;
        }
        try {
            var local = LocalDateTime.of(year, month, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(4)),
                    Integer.parseInt(m.group(5)), m.group(6) == null ? 0 : Integer.parseInt(m.group(6)));
            return local.toInstant(ZoneOffset.of(zone.substring(0, 3) + ":" + zone.substring(3)));
        } catch (DateTimeException e) {
            return null;
        }
    }
}
