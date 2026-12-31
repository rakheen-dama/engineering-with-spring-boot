package com.engineeringwithspringboot.showcase.topk.loancounter.windows;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/**
 * When the network's minutes, hours, days and months begin and end (contracts/windows.md). Hours are the same everywhere, which
 * is why only zones that are whole hours from UTC will do; a day begins at its first moment in the zone.
 */
public final class NetworkTime {

    /** The start of {@link Kind#EVER} in {@code window_totals}. */
    public static final Instant EVER = Instant.EPOCH;

    private static final Instant SINCE = Instant.parse("2020-01-01T00:00:00Z");
    private static final Instant UNTIL = Instant.parse("2100-01-01T00:00:00Z");

    private final ZoneId zone;

    public NetworkTime(ZoneId zone) {
        for (var at = SINCE; at != null && at.isBefore(UNTIL); ) {
            if (zone.getRules().getOffset(at).getTotalSeconds() % 3600 != 0) {
                throw new DateTimeException("NETWORK_TIME_ZONE must be whole hours from UTC, and " + zone + " isn't");
            }
            var change = zone.getRules().nextTransition(at);
            at = change == null ? null : change.getInstant();
        }
        this.zone = zone;
    }

    public ZoneId zone() {
        return zone;
    }

    /** The first moment of the minute, hour, day or month that this moment is in. */
    public Instant start(Kind kind, Instant at) {
        return switch (kind) {
            case MINUTE -> at.truncatedTo(ChronoUnit.MINUTES);
            case HOUR -> at.truncatedTo(ChronoUnit.HOURS);
            case DAY -> first(date(at));
            case MONTH -> first(date(at).withDayOfMonth(1));
            case EVER -> EVER;
        };
    }

    /** The first moment after the minute, hour, day or month that this moment is in. */
    public Instant end(Kind kind, Instant at) {
        return switch (kind) {
            case MINUTE -> start(kind, at).plus(1, ChronoUnit.MINUTES);
            case HOUR -> start(kind, at).plus(1, ChronoUnit.HOURS);
            case DAY -> first(date(at).plusDays(1));
            case MONTH -> first(date(at).withDayOfMonth(1).plusMonths(1));
            case EVER -> throw new IllegalArgumentException("ever has no end");
        };
    }

    /** Its date in the network's zone. */
    public LocalDate date(Instant at) {
        return LocalDate.ofInstant(at, zone);
    }

    private Instant first(LocalDate date) {
        return date.atStartOfDay(zone).toInstant();
    }
}
