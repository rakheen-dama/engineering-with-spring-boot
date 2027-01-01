package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Status;
import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Window;
import java.time.Instant;
import java.util.List;

/** {@code rank} is null for a title that isn't listed; its {@code loans} are 0 then, or null if it may just be too far down. */
record TitleAnswer(String titleId, String title, String author, String zone, Instant countedUpTo, Instant serverTime, State state,
                   List<InWindow> windows, List<OnDay> days) {

    record InWindow(Window window, Instant start, Instant end, Integer rank, Long loans) {
    }

    record OnDay(String id, Status status, Integer rank, Long loans) {
    }
}
