package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Every sheet there is, without its titles (contracts/events/sheets.schema.json). */
record SheetList(String zone, long revision, Instant computedAt, Instant countedUpTo, List<Entry> sheets) {

    /** @param revision the one the sheet was last sent with */
    record Entry(String kind, String id, Instant start, Instant end, Instant openUntil, LocalDate openUntilDay, Status status, long loans,
                 long cameInLater, long revision) {
    }
}
