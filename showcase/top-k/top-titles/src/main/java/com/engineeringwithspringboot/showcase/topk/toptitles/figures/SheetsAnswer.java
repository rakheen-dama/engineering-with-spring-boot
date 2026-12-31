package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Snapshot.SheetHead;
import java.time.Instant;
import java.util.List;

record SheetsAnswer(String zone, long revision, Instant computedAt, Instant countedUpTo, List<SheetHead> sheets, Instant serverTime, State state) {
}
