package com.engineeringwithspringboot.showcase.topk.loancounter.counting;

import static com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind.DAY;
import static com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind.EVER;
import static com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind.HOUR;
import static com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind.MINUTE;
import static com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind.MONTH;

import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Additions.Cell;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Additions.Sum;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Additions.Total;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.LastHour;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Copies that count, rolled up into the rows to write. */
final class Sums {

    private static final Kind[] CELLS = {HOUR, DAY, MONTH};

    private final Map<Cell, Long> minutes = new HashMap<>();
    private final Map<String, Long> lastHour = new HashMap<>();
    private final Map<Kind, Map<Cell, Long>> cells = new EnumMap<>(Kind.class);
    private final Map<String, Long> ever = new HashMap<>();
    private final Map<Total, Sum> totals = new HashMap<>();
    private long loans;

    Sums(Collection<CopyPart> copies, LastHour window, NetworkTime time) {
        for (var kind : CELLS) {
            cells.put(kind, new HashMap<>());
        }
        var starts = new HashMap<Total, Instant>();                   // of the few minutes there are: a zone's rules are slow
        for (var copy : copies) {
            loans += copy.loans();
            copy.minutes().forEach((cell, n) -> {
                var minute = cell.start();
                if (!minute.isBefore(window.start())) {               // an older one never comes back into the window
                    minutes.merge(cell, n, Long::sum);
                    total(MINUTE, minute, n, 0);
                    if (window.holds(minute)) {
                        lastHour.merge(cell.titleId(), n, Long::sum);
                    }
                }
                for (var kind : CELLS) {
                    var start = starts.computeIfAbsent(new Total(kind, minute), of -> time.start(of.kind(), of.start()));
                    cells.get(kind).merge(new Cell(cell.titleId(), start), n, Long::sum);
                    total(kind, start, n, 0);
                }
                ever.merge(cell.titleId(), n, Long::sum);
                total(EVER, NetworkTime.EVER, n, 0);
            });
            copy.cameInLater().forEach((sheet, n) -> total(sheet.kind(), sheet.start(), 0, n));
        }
    }

    private void total(Kind kind, Instant start, long n, long cameInLater) {
        totals.merge(new Total(kind, start), new Sum(n, cameInLater), Sum::plus);
    }

    long loans() {
        return loans;
    }

    /** Answers how many rows that took. */
    long write(JdbcClient db) {
        long rows = Additions.cells(db, MINUTE, minutes) + Additions.lastHour(db, lastHour);
        for (var kind : CELLS) {
            rows += Additions.cells(db, kind, cells.get(kind));
        }
        return rows + Additions.ever(db, ever) + Additions.totals(db, totals);
    }
}
