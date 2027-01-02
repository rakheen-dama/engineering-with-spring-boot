package com.engineeringwithspringboot.showcase.instagram.post.posts;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** What its sender takes a file for. It decides which limits hold; what the file really is, processing looks at. */
public enum Kind {
    PHOTO, VIDEO;

    @JsonValue
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Kind of(String key) {
        return valueOf(key.toUpperCase(Locale.ROOT));
    }
}
