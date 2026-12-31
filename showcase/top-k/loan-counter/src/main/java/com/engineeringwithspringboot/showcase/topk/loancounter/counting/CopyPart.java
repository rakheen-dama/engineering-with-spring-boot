package com.engineeringwithspringboot.showcase.topk.loancounter.counting;

import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Additions.Cell;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Additions.Total;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * What one partition has brought of one copy of a request, summed: a copy is one attempt to hand the request in, and only one of
 * a request's copies counts. A copy can come in several parts: on several partitions, or one after the other in two flushes.
 */
public final class CopyPart {

    private static final Set<Kind> SHEETS = EnumSet.of(Kind.HOUR, Kind.DAY, Kind.MONTH);

    private final int partition;
    private final String requestKey;
    private final String copy;
    private final Instant receivedAt;
    private final long firstOffset;
    private final Map<Cell, Long> minutes = new HashMap<>();
    private final Map<Total, Long> cameInLater = new HashMap<>();
    private long lastOffset;
    private boolean first;
    private long loans;
    private Instant earliest = Instant.MAX;
    private Instant latest = Instant.MIN;

    public CopyPart(int partition, String requestKey, String copy, Instant receivedAt, long firstOffset) {
        this.partition = partition;
        this.requestKey = requestKey;
        this.copy = copy;
        this.receivedAt = receivedAt;
        this.firstOffset = firstOffset;
    }

    /** @param first whether it is the request's first loan */
    public void add(long offset, Loan loan, boolean first, NetworkTime time) {
        lastOffset = offset;
        this.first |= first;
        loans++;
        earliest = loan.loanedAt().isBefore(earliest) ? loan.loanedAt() : earliest;
        latest = loan.loanedAt().isAfter(latest) ? loan.loanedAt() : latest;
        minutes.merge(new Cell(loan.titleId(), time.start(Kind.MINUTE, loan.loanedAt())), 1L, Long::sum);
        if (!loan.receivedAt().isBefore(time.end(Kind.HOUR, loan.loanedAt()))) {       // else for no longer stretch either
            for (var kind : SHEETS) {
                if (!loan.receivedAt().isBefore(time.end(kind, loan.loanedAt()))) {
                    cameInLater.merge(new Total(kind, time.start(kind, loan.loanedAt())), 1L, Long::sum);
                }
            }
        }
    }

    int partition() {
        return partition;
    }

    String requestKey() {
        return requestKey;
    }

    String copy() {
        return copy;
    }

    Instant receivedAt() {
        return receivedAt;
    }

    long firstOffset() {
        return firstOffset;
    }

    long lastOffset() {
        return lastOffset;
    }

    /** Whether the request's first loan is in it. */
    boolean first() {
        return first;
    }

    long loans() {
        return loans;
    }

    Instant earliest() {
        return earliest;
    }

    Instant latest() {
        return latest;
    }

    Map<Cell, Long> minutes() {
        return minutes;
    }

    Map<Total, Long> cameInLater() {
        return cameInLater;
    }
}
