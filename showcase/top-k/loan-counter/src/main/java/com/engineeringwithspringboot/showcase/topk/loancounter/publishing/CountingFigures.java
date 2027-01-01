package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.Instant;
import java.util.List;

/** How counting is doing, for the operator (contracts/events/counting.schema.json). */
record CountingFigures(String zone, long revision, Instant computedAt, Instant countedUpTo, List<Partition> partitions, Repeats repeats,
                       Notes<SetAside> setAside, Notes<Gap> gaps) {

    /** @param held a transaction is open, and nothing behind it can be read */
    record Partition(int partition, int shard, long position, long end, long waiting, Instant countedUpTo, double loansPerSecond,
                     double rowsPerSecond, boolean held) {
    }

    record Repeats(long requests, long lastMinute) {
    }

    record SetAside(int partition, long firstOffset, long lastOffset, String deskId, long loans, String reason, Instant at)
            implements Notes.Note {
        @Override
        @JsonIgnore
        public Instant noted() {
            return at;
        }
    }

    record Gap(int partition, String reason, long fromOffset, Long toOffset, Instant loanedFrom, Instant loanedTo, Instant noticedAt)
            implements Notes.Note {
        @Override
        @JsonIgnore
        public Instant noted() {
            return noticedAt;
        }
    }
}
