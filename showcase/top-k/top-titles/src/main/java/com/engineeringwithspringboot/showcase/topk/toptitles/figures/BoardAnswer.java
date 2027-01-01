package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Fact;
import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Window;
import java.time.Instant;
import java.util.List;

record BoardAnswer(Window window, String zone, Instant start, Instant end, long revision, Instant computedAt, Instant countedUpTo, long loans,
                   boolean incomplete, long waiting, List<Row> titles, List<Fact> facts, Instant serverTime, State state) {
}
