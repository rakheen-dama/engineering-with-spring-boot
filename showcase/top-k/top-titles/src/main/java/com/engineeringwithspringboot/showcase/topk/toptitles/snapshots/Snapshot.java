package com.engineeringwithspringboot.showcase.topk.toptitles.snapshots;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** What loan-counter publishes (contracts/events/*.schema.json). The titles are in order: the first has the most loans. */
public sealed interface Snapshot {

    long revision();

    Instant computedAt();

    Instant countedUpTo();

    record Listed(String titleId, long loans) {
    }

    record Board(Window window, String zone, Instant start, Instant end, long revision, Instant computedAt, Instant countedUpTo, long loans,
                 boolean incomplete, long waiting, List<Listed> titles, List<Fact> facts) implements Snapshot {
    }

    record Sheet(Kind kind, String id, Instant start, Instant end, Instant openUntil, LocalDate openUntilDay, Status status, long loans,
                 long cameInLater, String zone, long revision, Instant computedAt, Instant countedUpTo, List<Listed> titles) implements Snapshot {
    }

    record Sheets(String zone, long revision, Instant computedAt, Instant countedUpTo, List<SheetHead> sheets) implements Snapshot {
    }

    record SheetHead(Kind kind, String id, Instant start, Instant end, Instant openUntil, LocalDate openUntilDay, Status status, long loans,
                     long cameInLater, long revision) {
    }

    record Counting(String zone, long revision, Instant computedAt, Instant countedUpTo, List<Partition> partitions, Repeats repeats,
                    SetAside setAside, Gaps gaps) implements Snapshot {
    }

    record Partition(int partition, int shard, long position, long end, long waiting, Instant countedUpTo, BigDecimal loansPerSecond,
                     BigDecimal rowsPerSecond, boolean held) {
    }

    record Repeats(long requests, long lastMinute) {
    }

    record SetAside(long count, List<SetAsideRequest> latest) {
    }

    record SetAsideRequest(int partition, long firstOffset, long lastOffset, String deskId, long loans,
                           @Schema(allowableValues = {"unreadable", "refused-by-database"}) String reason, Instant at) {
    }

    record Gaps(long count, List<Gap> latest) {
    }

    record Gap(int partition, @Schema(allowableValues = {"records-expired", "log-shorter", "topic-recreated"}) String reason, long fromOffset,
               Long toOffset, Instant loanedFrom, Instant loanedTo, Instant noticedAt) {
    }
}
