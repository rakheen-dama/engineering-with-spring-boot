package com.engineeringwithspringboot.showcase.topk.desks.comparison;

import com.fasterxml.jackson.annotation.JsonValue;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

/** One comparison of the books, as contracts/openapi/stand-in.yaml has it. */
public record Comparison(int id, Status status, Reason reason, Instant startedAt, Instant finishedAt, Instant countedUpTo, long toHandIn,
                         List<Window> windows) {

    public enum Status {
        RUNNING, DONE, FAILED;

        @JsonValue
        String text() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Why it failed; null: for another reason, which is in the log. */
    public enum Reason {
        UNSETTLED, NOT_COUNTED_YET;

        @JsonValue
        String text() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }
    }

    /** @param handedIn by the desks' books, for the compared titles; {@code counted}: by the board, for the same ones */
    public record Window(String window, int titlesCompared, int titlesNotListed, long handedIn, long counted, int differ,
                         List<Differing> differing) {
    }

    public record Differing(String titleId, long handedIn, long counted) {
    }

    static Comparison begun(int id, Instant now) {
        return new Comparison(id, Status.RUNNING, null, now, null, null, 0, List.of());
    }

    Comparison failed(Reason why, Instant now, long toHandIn) {
        return new Comparison(id, Status.FAILED, why, startedAt, now, null, toHandIn, List.of());
    }

    Comparison done(Instant now, Instant countedUpTo, long toHandIn, List<Window> windows) {
        return new Comparison(id, Status.DONE, null, startedAt, now, countedUpTo, toHandIn, windows);
    }

    boolean running() {
        return status == Status.RUNNING;
    }
}
