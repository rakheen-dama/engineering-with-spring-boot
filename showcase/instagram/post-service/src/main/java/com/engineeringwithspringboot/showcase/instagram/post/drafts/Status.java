package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** Where a draft is on its way to being a post (contracts/drafts.md, "Statuses"). */
public enum Status {
    OPENING, UPLOADING, FINISHING, UPLOADED, PROCESSING, POSTED, REFUSED, DISCARDED;

    /** The other two are nobody's business: to its owner the draft isn't there yet, or any more. */
    public boolean isShown() {
        return this != OPENING && this != DISCARDED;
    }

    @JsonValue
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    static Status of(String key) {
        return valueOf(key.toUpperCase(Locale.ROOT));
    }
}
