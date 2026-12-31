package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Snapshot.Gaps;
import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Snapshot.Partition;
import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Snapshot.Repeats;
import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Snapshot.SetAside;
import java.time.Instant;
import java.util.List;

record CountingAnswer(String zone, long revision, Instant computedAt, Instant countedUpTo, List<Partition> partitions, Repeats repeats,
                      SetAside setAside, Gaps gaps, Instant serverTime, State state) {
}
