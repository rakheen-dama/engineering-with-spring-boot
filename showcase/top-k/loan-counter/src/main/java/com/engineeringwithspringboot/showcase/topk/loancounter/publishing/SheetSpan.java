package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind;
import java.time.Instant;

/** An hour, day or month that is over: which one, from {@code start} until before {@code end}. */
record SheetSpan(Kind kind, String id, Instant start, Instant end) {

    String key() {
        return "sheet:" + kind.text() + ":" + id;
    }
}
