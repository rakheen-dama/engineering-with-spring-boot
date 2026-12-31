package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import java.time.Instant;
import java.util.List;

/** One window that is under way (contracts/events/board.schema.json). */
record Board(Window window, String zone, Instant start, Instant end, long revision, Instant computedAt, Instant countedUpTo, long loans,
             boolean incomplete, long waiting, List<Title> titles, List<Fact> facts) {
}
