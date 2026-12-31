package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.engineeringwithspringboot.showcase.topk.loancounter.CounterProperties;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Missing;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.springframework.stereotype.Component;

/** Which sheets there are, and how long loans of one can still come in (contracts/windows.md, "The sheets"). */
@Component
class Sheets {

    private static final int HOURS = 24;
    private static final int DAYS = 8;
    private static final int MONTHS = 2;
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("uuuu-MM");

    private final NetworkTime time;
    private final Duration oldest;
    private final Duration clockAllowance;

    Sheets(NetworkTime time, CounterProperties properties) {
        this.time = time;
        this.oldest = properties.oldest();
        this.clockAllowance = properties.clockAllowance();
    }

    /** Hours, days, months; the latest first in each. */
    List<SheetSpan> listed(Instant now) {
        var listed = new ArrayList<SheetSpan>();
        addLast(listed, HOURS, Kind.HOUR, now);
        addLast(listed, DAYS, Kind.DAY, now);
        addLast(listed, MONTHS, Kind.MONTH, now);
        return listed;
    }

    private void addLast(List<SheetSpan> listed, int number, Kind kind, Instant now) {
        var end = time.start(kind, now);
        for (int i = 0; i < number; i++) {
            var start = time.start(kind, end.minusMillis(1));
            listed.add(new SheetSpan(kind, id(kind, start), start, end));
            end = start;
        }
    }

    private String id(Kind kind, Instant start) {
        return switch (kind) {
            case HOUR -> HOUR.format(start);
            case DAY -> time.date(start).toString();
            case MONTH -> MONTH.format(time.date(start));
            case MINUTE, EVER -> throw new IllegalArgumentException("there are no sheets by " + kind);
        };
    }

    /** The first moment at which its loans are refused as too old. */
    Instant openUntil(SheetSpan sheet) {
        return sheet.end().plus(oldest);
    }

    /** The last day on which its loans are taken. */
    LocalDate openUntilDay(SheetSpan sheet) {
        return time.date(openUntil(sheet).minusMillis(1));
    }

    Status status(SheetSpan sheet, Instant countedUpTo, Collection<Missing> missing) {
        if (missing.stream().anyMatch(some -> some.touches(sheet.start(), sheet.end()))) {
            return Status.INCOMPLETE;
        }
        return countedUpTo.isBefore(openUntil(sheet).plus(clockAllowance)) ? Status.OPEN : Status.FINAL;
    }
}
