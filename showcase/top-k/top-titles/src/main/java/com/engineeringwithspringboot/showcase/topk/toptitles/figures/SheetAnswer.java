package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Kind;
import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Status;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

record SheetAnswer(Kind kind, String id, Instant start, Instant end, Instant openUntil, LocalDate openUntilDay, Status status, long loans,
                   long cameInLater, String zone, long revision, Instant computedAt, Instant countedUpTo, List<Row> titles, Instant serverTime,
                   State state) {
}
