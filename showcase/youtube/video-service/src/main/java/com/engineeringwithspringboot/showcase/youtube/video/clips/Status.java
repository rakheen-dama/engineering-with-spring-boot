package com.engineeringwithspringboot.showcase.youtube.video.clips;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** contracts/README.md, "A clip's status", and the two that nobody is shown. */
public enum Status {
    /** The row is there, the upload in storage isn't yet. */
    OPENING,
    UNFINISHED, FINISHING, UPLOADED, PROCESSING, READY, REFUSED,
    /** Gone, for everybody but the sweep that cleans up after it. */
    DISCARDED;

    @JsonValue
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    @JsonCreator
    public static Status of(String key) {
        return valueOf(key.toUpperCase(Locale.ROOT));
    }

    public boolean isShown() {
        return this != OPENING && this != DISCARDED;
    }

    /** Nothing changes it any more. */
    public boolean isFinal() {
        return this == READY || this == REFUSED || this == DISCARDED;
    }
}
