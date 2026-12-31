package com.engineeringwithspringboot.showcase.topk.toptitles.snapshots;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Locale;

public enum Status {
    @JsonProperty("open") OPEN,
    @JsonProperty("final") FINAL,
    @JsonProperty("incomplete") INCOMPLETE;

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
