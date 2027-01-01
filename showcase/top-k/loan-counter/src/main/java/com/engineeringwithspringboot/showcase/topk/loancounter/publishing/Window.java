package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.fasterxml.jackson.annotation.JsonValue;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.LastHour;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.time.Instant;

/** The board's windows: what is under way (contracts/windows.md, "The board"). */
enum Window {

    LAST_60_MINUTES("last-60-minutes", Kind.MINUTE), TODAY("today", Kind.DAY), THIS_MONTH("this-month", Kind.MONTH), EVER("ever", Kind.EVER);

    private final String text;
    private final Kind kind;

    Window(String text, Kind kind) {
        this.text = text;
        this.kind = kind;
    }

    @JsonValue
    String text() {
        return text;
    }

    /** What its loans are added up over. */
    Kind kind() {
        return kind;
    }

    String key() {
        return "board:" + text;
    }

    /** Null for {@link #EVER}, like its end. */
    Instant start(NetworkTime time, Instant now) {
        return switch (this) {
            case LAST_60_MINUTES -> new LastHour(time.start(Kind.MINUTE, now)).start();
            case TODAY, THIS_MONTH -> time.start(kind, now);
            case EVER -> null;
        };
    }

    Instant end(NetworkTime time, Instant now) {
        return this == EVER ? null : time.end(kind, now);
    }
}
