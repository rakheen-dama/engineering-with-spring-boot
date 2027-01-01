package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** One closed hour, day or month (contracts/events/sheet.schema.json). */
record Sheet(String kind, String id, Instant start, Instant end, Instant openUntil, LocalDate openUntilDay, Status status, long loans,
             long cameInLater, long revision, String zone, Instant computedAt, Instant countedUpTo, List<Title> titles) {
}
